package ai.dashlink.sdk

import java.net.HttpURLConnection
import java.net.URI

/**
 * One-shot `deferred_miss` report:
 * `POST https://<host>/_dl/deferred-miss?platform=android&reason=no_referrer&sdk=android&sdk_version=<ver>`
 * with `X-API-Key`, no body. No click id and no device identifiers are sent.
 * The edge answers 204. Fire-and-forget: the result is ignored and never retried.
 */
internal object MissReporter {
    const val DEFAULT_HOST = "dshl.in"
    const val PATH = "/_dl/deferred-miss"

    /** First configured Dynamic Link host, else `dshl.in`. */
    fun missHost(hosts: Collection<String>): String {
        val first = hosts.firstOrNull()
            ?.trim()
            ?.lowercase()
            ?.removePrefix("https://")
            ?.removePrefix("http://")
            ?.substringBefore('/')
            ?.takeIf { it.isNotEmpty() }
        return first ?: DEFAULT_HOST
    }

    fun missUri(hosts: Collection<String>, reason: String, sdkVersion: String): URI {
        val query = "platform=android&reason=" + reason + "&sdk=android&sdk_version=" + sdkVersion
        return URI("https", missHost(hosts), PATH, query, null)
    }

    fun send(uri: URI, apiKey: String): Int {
        val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 8_000
            requestMethod = "POST"
            doOutput = true
            setFixedLengthStreamingMode(0)
            setRequestProperty("User-Agent", "DashlinkAndroid/" + Dashlink.SDK_VERSION)
            setRequestProperty("X-API-Key", apiKey)
        }
        try {
            conn.outputStream.close()
            return conn.responseCode
        } finally {
            conn.disconnect()
        }
    }
}
