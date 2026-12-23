package com.mygymapp.data.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OkHttp client for `POST /v1/readiness` — the readiness-event counterpart of [SyncApi],
 * kept as a separate small class rather than parameterizing [SyncApi] by record type
 * (docs/SYNC.md "Extensibility": duplication here is the deliberate trade for not touching
 * the already-verified session sync code path).
 */
@Singleton
class ReadinessSyncApi @Inject constructor() {

    private val client = SyncHttpClients.standard

    fun postReadiness(
        serverUrl: String,
        bearerToken: String,
        eventId: String,
        relPath: String,
        contentHash: String,
        appVersion: String,
        file: File,
        stepsAvgPerDay: Double? = null,
        stepsDaysSpanned: Int? = null,
        stepsPreviousDay: Long? = null,
        sleepQuality: Int? = null,
        baseHash: String = "",
    ): SyncResult {
        val envelope = JSONObject().apply {
            put("eventId", eventId)
            put("relPath", relPath)
            put("contentHash", contentHash)
            put("baseHash", baseHash)
            put("appVersion", appVersion)
            put("clientSentAt", Instant.now().toString())
            // Also present in the attached file's frontmatter; duplicated here so the
            // server can read/validate/store them without parsing the Markdown body first
            // (same reasoning as the other envelope fields). JSONObject.put(String, null)
            // would throw NullPointerException, hence NULL rather than omitting the key —
            // see docs/SYNC.md for why the server must treat a present-but-null key as
            // "no previous checkpoint to diff against" and not coerce it to 0.
            put("stepsAvgPerDay", stepsAvgPerDay ?: JSONObject.NULL)
            put("stepsDaysSpanned", stepsDaysSpanned ?: JSONObject.NULL)
            put("stepsPreviousDay", stepsPreviousDay ?: JSONObject.NULL)
            // Self-reported sleep quality 1..5, or JSON null when the user didn't rate it.
            // Same present-but-null contract as the steps fields — the server must not
            // coerce a null to 0. The same eventId may be re-sent with a new contentHash
            // when the user rates their sleep after the measurement was first uploaded.
            put("sleepQuality", sleepQuality ?: JSONObject.NULL)
        }.toString()

        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addPart(
                MultipartBody.Part.createFormData(
                    "envelope",
                    null,
                    envelope.toRequestBody("application/json".toMediaType()),
                )
            )
            .addPart(
                MultipartBody.Part.createFormData(
                    "file",
                    file.name,
                    file.asRequestBody("text/markdown".toMediaType()),
                )
            )
            .build()

        return try {
            SyncUrlValidator.errorFor(serverUrl)?.let { return SyncResult.Failure(it) }
            val url = SyncUrlValidator.requestUrlOrNull(serverUrl, "v1", "sync-safe", "readiness")
                ?: return SyncResult.Failure("Invalid URL")
            val request = Request.Builder().url(url)
                .header("Authorization", "Bearer $bearerToken").post(body).build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val status = parseSyncReceipt(response.body?.string().orEmpty(), "eventId", eventId)
                        ?: return SyncResult.Failure("Invalid server receipt")
                    SyncResult.Success(status)
                } else {
                    SyncResult.Failure("HTTP ${response.code}: ${response.body?.string()?.take(200)}")
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            SyncResult.Failure("${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
