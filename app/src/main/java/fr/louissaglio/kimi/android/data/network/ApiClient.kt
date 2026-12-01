package fr.louissaglio.kimi.android.data.network

import fr.louissaglio.kimi.android.data.DataError
import fr.louissaglio.kimi.android.data.settings.ServerSettings
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Every REST call goes through here; every failure comes back as a [DataError].
 * Deliberately no caching and no retries. */
class ApiClient(
    private val client: OkHttpClient,
    val json: Json,
) {
    fun baseUrl(settings: ServerSettings): String = settings.serverUrl.trim().trimEnd('/')

    /** Every JSON endpoint of the server takes an object. */
    fun jsonBody(build: JsonObjectBuilder.() -> Unit): RequestBody =
        buildJsonObject(build).toString().toRequestBody(JSON_MEDIA_TYPE)

    suspend fun <T> get(settings: ServerSettings, path: String, parse: (String) -> Result<T>): Result<T> =
        when (val request = request(settings, path)) {
            null -> Result.failure(DataError.InvalidUrl)
            else -> execute(request, parse)
        }

    suspend fun <T> post(
        settings: ServerSettings,
        path: String,
        body: RequestBody,
        parse: (String) -> Result<T>,
    ): Result<T> =
        when (val request = request(settings, path, body)) {
            null -> Result.failure(DataError.InvalidUrl)
            else -> execute(request, parse)
        }

    /** For binary downloads. */
    suspend fun <T> getResponse(settings: ServerSettings, path: String, read: (Response) -> Result<T>): Result<T> =
        when (val request = request(settings, path)) {
            null -> Result.failure(DataError.InvalidUrl)
            else -> executeResponse(request, read)
        }

    /** Null for an invalid URL. */
    fun request(settings: ServerSettings, path: String, body: RequestBody? = null): Request? = try {
        Request.Builder()
            .url(baseUrl(settings) + path)
            .apply { if (body != null) post(body) }
            .build()
    } catch (e: IllegalArgumentException) {
        null
    }

    suspend fun <T> execute(request: Request, parse: (String) -> Result<T>): Result<T> =
        executeResponse(request) { response -> parse(response.body?.string().orEmpty()) }

    /** `execute()` blocks and ignores coroutine cancellation, so a cancelled GET aborts
     * its call instead of waiting for the read timeout. A POST is left to finish: aborting
     * it could drop a prompt the server half-received. */
    suspend fun <T> executeResponse(request: Request, read: (Response) -> Result<T>): Result<T> =
        withContext(Dispatchers.IO) {
            val call = client.newCall(request)
            val abortOnCancel = if (request.method == "GET") {
                // UNDISPATCHED: armed before execute() starts, even if cancelled first.
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
            } else {
                null
            }
            try {
                call.execute().use { response ->
                    when {
                        response.code == 401 -> Result.failure(DataError.Auth)
                        !response.isSuccessful -> Result.failure(DataError.Http(response.code))
                        else -> try {
                            read(response)
                        } catch (e: SerializationException) {
                            Result.failure(DataError.MalformedResponse(e))
                        }
                    }
                }
            } catch (e: IOException) {
                Result.failure(DataError.Network(e))
            } finally {
                abortOnCancel?.cancel()
            }
        }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
