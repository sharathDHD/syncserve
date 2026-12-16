package io.syncserve.app.service

import android.util.Log
import io.syncserve.app.data.AppConfig
import io.syncserve.app.model.Config
import io.syncserve.app.model.Connections
import io.syncserve.app.model.Event
import io.syncserve.app.model.SystemStatus
import io.syncserve.app.model.SystemVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * REST client for the local Syncthing engine. Requests target the engine's
 * GUI address on the loopback interface and are authenticated with the
 * X-API-Key header, exactly like Syncthing-Fork's RestApi.
 *
 * Design note: reads decode into typed models. Writes are either whole-body
 * POSTs (restart, shutdown) or field-level PATCHes (pausing a folder or
 * device), which the engine merges into its own config - so unknown config
 * fields can never be dropped by a read-modify-write cycle.
 */
class RestApi(private val appConfig: AppConfig) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    /** Unauthenticated health probe; used while the engine is booting. */
    suspend fun health(): Boolean = withContext(Dispatchers.IO) {
        try {
            client.newCall(
                Request.Builder().url("$BASE_URL/rest/noauth/health").build()
            ).execute().use { it.isSuccessful }
        } catch (e: IOException) {
            false
        }
    }

    suspend fun systemStatus(): SystemStatus? = get("/rest/system/status")

    suspend fun systemVersion(): SystemVersion? = get("/rest/system/version")

    suspend fun connections(): Connections? = get("/rest/system/connections")

    suspend fun config(): Config? = get("/rest/config")

    suspend fun events(since: Long): List<Event>? =
        get("/rest/events?since=$since&timeout=$EVENTS_TIMEOUT_S")

    /** Asks the engine to shut down gracefully. */
    suspend fun shutdown(): Boolean = post("/rest/system/shutdown")

    suspend fun restart(): Boolean = post("/rest/system/restart")

    /**
     * Pauses or resumes one folder.
     *
     * PATCH sends only the changed field and lets the engine merge it into
     * its config, so no other field can be dropped on the way - safer than
     * a read-modify-write of the full folder object. Supported since the
     * Syncthing v2 REST API (verified against v2.2.0).
     */
    suspend fun setFolderPaused(folderId: String, paused: Boolean): Boolean =
        patch("/rest/config/folders/${encodePathSegment(folderId)}", """{"paused":$paused}""")

    /** Pauses or resumes one device; see [setFolderPaused]. */
    suspend fun setDevicePaused(deviceId: String, paused: Boolean): Boolean =
        patch("/rest/config/devices/${encodePathSegment(deviceId)}", """{"paused":$paused}""")

    /** Encodes a path segment; unlike URLEncoder, spaces become %20, not '+'. */
    private fun encodePathSegment(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    private fun newRequest(path: String, method: String, body: String?): Request {
        val builder = Request.Builder()
            .url(BASE_URL + path)
            .header("X-API-Key", appConfig.apiKey.orEmpty())
        return when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((body ?: "").toRequestBody(JSON_MEDIA_TYPE))
            "PUT" -> builder.put((body ?: "").toRequestBody(JSON_MEDIA_TYPE))
            else -> builder.method(method, body?.toRequestBody(JSON_MEDIA_TYPE))
        }.build()
    }

    private suspend inline fun <reified T> get(path: String): T? = withContext(Dispatchers.IO) {
        try {
            client.newCall(newRequest(path, "GET", null)).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                response.body?.string()?.let { json.decodeFromString<T>(it) }
            }
        } catch (e: Exception) {
            Log.d(TAG, "GET $path failed: ${e.message}")
            null
        }
    }

    private suspend fun post(path: String): Boolean = withContext(Dispatchers.IO) {
        try {
            client.newCall(newRequest(path, "POST", "{}")).execute()
                .use { it.isSuccessful }
        } catch (e: Exception) {
            Log.d(TAG, "POST $path failed: ${e.message}")
            false
        }
    }

    /** Partial update of a config object; only the changed fields are sent. */
    private suspend fun patch(path: String, body: String): Boolean = withContext(Dispatchers.IO) {
        try {
            client.newCall(newRequest(path, "PATCH", body)).execute()
                .use { it.isSuccessful }
        } catch (e: Exception) {
            Log.d(TAG, "PATCH $path failed: ${e.message}")
            false
        }
    }

    companion object {
        private const val TAG = "RestApi"
        private const val BASE_URL = "http://127.0.0.1:8384"
        private const val CONNECT_TIMEOUT_S = 5L

        /** Generous on purpose: /rest/events is a long-polling endpoint. */
        private const val READ_TIMEOUT_S = 35L

        /** Server-side long-poll cap, kept below [READ_TIMEOUT_S] so the
         * engine answers with an empty list instead of the client timing
         * out and reconnecting every idle cycle. */
        private const val EVENTS_TIMEOUT_S = 25L
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}
