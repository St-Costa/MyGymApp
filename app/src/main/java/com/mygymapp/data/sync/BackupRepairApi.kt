package com.mygymapp.data.sync

import com.mygymapp.BuildConfig
import com.mygymapp.data.parser.MarkdownParser
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton

enum class BackupRecordType(val endpoint: String, val idKey: String?) {
    EXERCISE("repo", null), ROUTINE("repo", null), SESSION("sessions", "sessionId"),
    READINESS("readiness", "eventId"), SCALE("scale-weighins", "weighInId"),
    ECG("ecg", "sessionId"), OTHER("repo", null),
}

internal data class BackupLocalRecord(
    val type: BackupRecordType,
    val relPath: String,
    val id: String,
    val file: File,
)

internal enum class BackupComparison { MATCH, MISSING, CONFLICT }

internal fun compareBackupHash(localHash: String, serverHash: String?): BackupComparison = when {
    serverHash == null -> BackupComparison.MISSING
    serverHash == localHash -> BackupComparison.MATCH
    else -> BackupComparison.CONFLICT
}

/** Conditional repair endpoints refuse to replace a different existing server file. */
@Singleton
class BackupRepairApi @Inject constructor() {
    internal fun post(
        serverUrl: String, token: String, record: BackupLocalRecord, bytes: ByteArray, baseHash: String? = null,
    ): SyncResult {
        return try {
            SyncUrlValidator.errorFor(serverUrl)?.let { return SyncResult.Failure(it) }
            val payload = if (record.type == BackupRecordType.ECG) {
                ByteArrayOutputStream().use { out ->
                    GZIPOutputStream(out).use { it.write(bytes) }
                    out.toByteArray()
                }
            } else bytes
            val hash = "sha256:" + MessageDigest.getInstance("SHA-256").digest(payload)
                .joinToString("") { "%02x".format(it) }
            val envelope = JsonObject().apply {
                addProperty("relPath", record.relPath)
                addProperty("contentHash", hash)
                addProperty("appVersion", BuildConfig.VERSION_NAME)
                addProperty("clientSentAt", Instant.now().toString())
                if (baseHash != null) {
                    addProperty("baseHash", baseHash)
                    addProperty("mustExist", true)
                }
                record.type.idKey?.let { addProperty(it, record.id) }
                if (record.type == BackupRecordType.ECG) addProperty("encoding", "gzip")
                if (record.type == BackupRecordType.READINESS) {
                    // The safe-update endpoint uses envelope metadata; derive it from the exact snapshot.
                    val fields = if (baseHash != null) MarkdownParser.parse(bytes.toString(Charsets.UTF_8)).frontmatter else emptyMap()
                    val steps = fields["stepsAvgPerDay"] as? Number
                    val days = fields["stepsDaysSpanned"] as? Number
                    val sleep = fields["sleepQuality"] as? Number
                    if (steps == null) add("stepsAvgPerDay", JsonNull.INSTANCE) else addProperty("stepsAvgPerDay", steps.toDouble())
                    if (days == null) add("stepsDaysSpanned", JsonNull.INSTANCE) else addProperty("stepsDaysSpanned", days.toInt())
                    if (sleep == null) add("sleepQuality", JsonNull.INSTANCE) else addProperty("sleepQuality", sleep.toInt())
                }
            }
            val mode = if (baseHash == null) "repair" else "sync-safe"
            val url = SyncUrlValidator.requestUrlOrNull(serverUrl, "v1", mode, record.type.endpoint)
                ?: return SyncResult.Failure("Invalid server URL")
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("envelope", null, envelope.toString().toRequestBody("application/json".toMediaType()))
                .addFormDataPart("file", record.file.name, payload.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").post(body).build()
            val client = if (record.type == BackupRecordType.ECG) SyncHttpClients.ecg else SyncHttpClients.standard
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return SyncResult.Failure("HTTP ${response.code}: ${response.body?.string()?.take(200)}")
                }
                val receiptKey = record.type.idKey ?: "relPath"
                val receiptId = if (record.type.idKey == null) record.relPath else record.id
                val status = parseSyncReceipt(response.body?.string().orEmpty(), receiptKey, receiptId)
                    ?: return SyncResult.Failure("Invalid server receipt")
                SyncResult.Success(status, bytesSent = payload.size.toLong())
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            SyncResult.Failure("${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
