package ai.dashlink.sdk

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets

internal fun normalizeSdkApiKey(apiKey: String): String {
    val trimmed = apiKey.trim()
    if (!trimmed.startsWith("dlk_sdk_")) {
        throw DashlinkException("Dashlink.configure requires a Dynamic Link API key (prefix dlk_sdk_)")
    }
    return trimmed
}

internal data class ResolveResponse(
    val statusCode: Int,
    val body: JSONObject,
)

internal class DashlinkHttpException(
    val statusCode: Int,
    message: String,
) : DashlinkException(message)

internal object ResolveClient {
    fun fetch(
        uri: URI,
        apiKey: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): JSONObject = fetchWithStatus(uri, apiKey, extraHeaders).body

    fun fetchWithStatus(
        uri: URI,
        apiKey: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): ResolveResponse {
        val url = uri.toURL()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 8_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "DashlinkAndroid/${Dashlink.SDK_VERSION}")
            setRequestProperty("X-API-Key", apiKey)
            extraHeaders.forEach { (name, value) ->
                setRequestProperty(name, value)
            }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
            }.orEmpty()
            if (code !in 200..299) {
                throw DashlinkHttpException(code, "JSON resolve failed HTTP $code: ${body.take(200)}")
            }
            return ResolveResponse(code, parseJson(body))
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseJson(body: String): JSONObject = JSONObject(body)
}

open class DashlinkException(message: String, cause: Throwable? = null) : Exception(message, cause)
