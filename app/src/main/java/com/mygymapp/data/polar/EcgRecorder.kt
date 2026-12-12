package com.mygymapp.data.polar

import com.mygymapp.data.util.AppLogger
import com.mygymapp.data.repository.FileManager
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

/**
 * Writes raw ECG samples to disk during an active session.
 *
 * File format: `gymdata/ecg/{sessionId}.ecg`
 *   - Header (20 bytes):
 *     - Magic "MYGMECG1" (8 bytes ASCII)
 *     - Sample rate Int (4 bytes, big-endian) -- typically 130
 *     - Start timestamp Long (8 bytes, big-endian, ns since epoch)
 *   - Body: sequence of Int16 voltage samples (big-endian, µV clamped to ±32767)
 *
 * 130 Hz × 60 min × 2 B ≈ 940 KB per session uncompressed. File is ephemeral: local
 * analysis no longer runs at all (moved server-side, see docs/SYNC.md "Fourth record
 * type: raw ECG"). On register/abandon it's either deleted immediately (sync not
 * configured — nothing would ever consume it) or queued for upload and deleted
 * only once EcgSyncWorker confirms the server received it (or after 30 days pending).
 * MYGMECG1 cannot encode gaps: after a restart the first contiguous raw segment is
 * retained and subsequent live samples are not appended to that file. Full segmented
 * recording needs a versioned server protocol; never synthesize continuity across a gap.
 */
/**
 * Minimal logging seam for [EcgRecorder]: `android.util.Log` throws in JVM unit tests, so
 * the recorder talks to this instead. Production binding lives in `di/AppModule`.
 */
interface EcgRecordLogger {
    fun d(message: String)
    fun e(message: String, error: Throwable? = null)
}

/** Production backend: debug lines go to logcat + the crash-report trail, errors to `app.log`. */
class AndroidEcgRecordLogger @Inject constructor(
    private val appLogger: AppLogger,
) : EcgRecordLogger {
    override fun d(message: String) = appLogger.d(TAG, message)

    override fun e(message: String, error: Throwable?) = appLogger.e(TAG, message, error)

    companion object {
        private const val TAG = "EcgRecorder"
    }
}

@Singleton
class EcgRecorder @Inject constructor(
    private val fileManager: FileManager,
    private val logger: EcgRecordLogger,
) {
    companion object {
        private const val TAG = "EcgRecorder"
        private const val MAGIC = "MYGMECG1"
        private const val FLUSH_EVERY_SAMPLES = 260 // ~2 seconds at 130Hz

        /**
         * Wall-clock ns-since-epoch for the file header. Must be derived from
         * `currentTimeMillis`, NEVER `System.nanoTime()`: nanoTime is monotonic-since-boot
         * (no epoch), and the server correlates cardio blocks to ECG samples via
         * `startTimestamp + sampleRate` — a boot-relative base shifted every offset by an
         * arbitrary amount. Pure seam (`nowMs` injectable) for unit tests.
         */
        fun epochTimestampNs(nowMs: Long = System.currentTimeMillis()): Long = nowMs * 1_000_000L
    }

    private var sampleChannel: Channel<Int>? = null
    private var currentSessionId: String? = null
    private var writerJob: Job? = null

    // All file I/O runs here, never on the caller's thread: start/writeSample/stop are
    // invoked on the Polar SDK's BLE callback thread, and blocking it (even a ~2s-spaced
    // flush on a busy flash) stalls HR delivery on the same scheduler. Samples travel
    // through an UNLIMITED channel — trySend never blocks, drops nothing, and stop()
    // closes the channel so the writer drains every queued sample before closing.
    //
    // Single-threaded on purpose, and the file OPEN lives inside the writer task too: a
    // fast stop() → start() must not let the new recording's truncate+header land before
    // the retired writer's final flush (that interleaving corrupts the new file's tail).
    // Each writer joins its predecessor, making open/write/close strictly sequential with
    // zero blocking on the caller side. App-lifetime singleton, so neither the scope nor
    // the thread is ever shut down.
    private val writerDispatcher =
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "ecg-writer") }
            .asCoroutineDispatcher()
    private val ioScope = CoroutineScope(SupervisorJob() + writerDispatcher)

    @Synchronized
    fun start(sessionId: String, sampleRate: Int, startTimestampNs: Long) {
        stop() // ensure any previous is closed
        val channel = Channel<Int>(Channel.UNLIMITED)
        sampleChannel = channel
        currentSessionId = sessionId
        logger.d("ECG recording started: $sessionId")
        val previous = writerJob
        writerJob = ioScope.launch {
            previous?.join()
            val file = fileFor(sessionId)
            // MYGMECG1 has one epoch + a fixed sample rate and cannot encode gaps.
            // Keep the first contiguous segment: neither truncate real samples nor
            // concatenate a resumed stream under a fictitious continuous timeline.
            if (file.length() > 20L) {
                logger.e("ECG interrupted for $sessionId: preserving the first contiguous segment; raw recording cannot resume without gap support")
                channel.cancel()
                synchronized(this@EcgRecorder) {
                    if (sampleChannel === channel) sampleChannel = null
                }
                return@launch
            }
            val stream = try {
                DataOutputStream(BufferedOutputStream(FileOutputStream(file))).also { s ->
                    s.writeBytes(MAGIC)
                    s.writeInt(sampleRate)
                    s.writeLong(startTimestampNs)
                    s.flush()
                }
            } catch (e: Exception) {
                channel.cancel()
                synchronized(this@EcgRecorder) {
                    if (sampleChannel === channel) sampleChannel = null
                }
                logger.e("Failed to start ECG recording", e)
                return@launch
            }
            var sampleCount = 0
            var sinceFlush = 0
            try {
                for (v in channel) {
                    stream.writeShort(
                        v.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()),
                    )
                    sampleCount++
                    if (++sinceFlush >= FLUSH_EVERY_SAMPLES) {
                        stream.flush()
                        sinceFlush = 0
                    }
                }
            } catch (e: Exception) {
                logger.e("Failed to write ECG sample", e)
            }
            try {
                stream.flush()
                stream.close()
                logger.d("ECG recording stopped: $sampleCount samples for session $sessionId")
            } catch (e: Exception) {
                logger.e("Failed to close ECG file", e)
            } finally {
                channel.cancel()
                synchronized(this@EcgRecorder) {
                    if (sampleChannel === channel) sampleChannel = null
                }
            }
        }
    }

    @Synchronized
    fun writeSample(voltageMicrovolts: Int) {
        // Non-blocking by construction: UNLIMITED trySend always succeeds while recording.
        sampleChannel?.trySend(voltageMicrovolts)
    }

    @Synchronized
    fun stop() {
        val channel = sampleChannel
        val session = currentSessionId
        sampleChannel = null
        currentSessionId = null
        // Closing lets the writer coroutine drain the queue, then flush + close the file.
        // The next writer joins this drain; same-session restarts preserve this file.
        channel?.close()
        if (channel != null) {
            logger.d("ECG recording stopping for session $session (draining)")
        }
    }

    /**
     * Suspends until every recording task submitted so far (open/write/close) has run.
     * Call before reading a just-stopped file (e.g. the end-of-session sync enqueue),
     * otherwise the read can miss the final not-yet-flushed tail. This is
     * a join of the actual writer, including any suspended channel drain.
     */
    suspend fun awaitIdle() {
        val pending = synchronized(this) { writerJob }
        pending?.join()
    }

    @Synchronized
    fun isRecording(): Boolean = sampleChannel != null

    fun fileFor(sessionId: String): File {
        return File(fileManager.getDir("ecg"), "$sessionId.ecg")
    }

    @Synchronized
    fun delete(sessionId: String) {
        if (currentSessionId == sessionId) stop()
        val previous = writerJob
        writerJob = ioScope.launch {
            previous?.join()
            val file = fileFor(sessionId)
            if (file.exists() && file.delete()) logger.d("Deleted ECG file for session $sessionId")
        }
    }
}
