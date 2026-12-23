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
 * OkHttp client for `POST /v1/scale-weighins` — the weigh-in counterpart of [SyncApi] /
 * [ReadinessSyncApi]. Same dedicated-class-per-record-type reasoning (docs/SYNC.md
 * "Extensibility").
 */
@Singleton
class ScaleWeighInSyncApi @Inject constructor() {

    private val client = SyncHttpClients.standard

    fun postWeighIn(
        serverUrl: String,
        bearerToken: String,
        weighInId: String,
        relPath: String,
        contentHash: String,
        appVersion: String,
        file: File,
        baseHash: String = "",
    ): SyncResult {
        val envelope = JSONObject().apply {
            put("weighInId", weighInId)
            put("relPath", relPath)
            put("contentHash", contentHash)
            put("baseHash", baseHash)
            put("appVersion", appVersion)
            put("clientSentAt", Instant.now().toString())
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
            val url = SyncUrlValidator.requestUrlOrNull(serverUrl, "v1", "sync-safe", "scale-weighins")
                ?: return SyncResult.Failure("Invalid URL")
            val request = Request.Builder().url(url)
                .header("Authorization", "Bearer $bearerToken").post(body).build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val status = parseSyncReceipt(response.body?.string().orEmpty(), "weighInId", weighInId)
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
