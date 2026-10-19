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

internal object ResolveClient {
    fun fetch(uri: URI, apiKey: String): Map<String, String> {
        val url = uri.toURL()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 8_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "DashlinkAndroid/${Dashlink.SDK_VERSION}")
            setRequestProperty("X-API-Key", apiKey)
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
            }.orEmpty()
            if (code !in 200..299) {
                throw DashlinkException("JSON resolve failed HTTP $code: ${body.take(200)}")
            }
            return parseObject(body)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseObject(body: String): Map<String, String> {
        val json = JSONObject(body)
        val out = linkedMapOf<String, String>()
        json.keys().forEach { key ->
            val value = json.opt(key) ?: return@forEach
            out[key] = value.toString()
        }
        return out
    }
}

class DashlinkException(message: String, cause: Throwable? = null) : Exception(message, cause)
