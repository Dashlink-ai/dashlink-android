package ai.dashlink.sdk

import java.net.URI
import java.net.URLDecoder

internal object LinkParser {
    private val wellKnown = listOf("/.well-known/", "/favicon", "/robots.txt")

    fun parseUri(raw: String?): URI? {
        if (raw.isNullOrBlank()) return null
        return try {
            val decoded = if (raw.contains("%3A%2F%2F") || raw.contains("%3a%2f%2f")) {
                URLDecoder.decode(raw, "UTF-8")
            } else {
                raw
            }
            val trimmed = decoded.trim()
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else if (trimmed.contains("://")) {
                trimmed
            } else {
                return extractHttps(trimmed)
            }
            URI(withScheme)
        } catch (_: Exception) {
            extractHttps(raw)
        }
    }

    /**
     * Play Install Referrer is the urlencoded short URL. Play also sometimes
     * wraps campaign params; scan for an https URL if the whole string is not one.
     */
    fun referrerToUri(referrer: String?): URI? {
        if (referrer.isNullOrBlank()) return null
        parseUri(referrer)?.let { if (it.scheme == "https" || it.scheme == "http") return it }
        val decoded = try {
            URLDecoder.decode(referrer, "UTF-8")
        } catch (_: Exception) {
            referrer
        }
        extractHttps(decoded)?.let { return it }
        return parseUri(decoded)
    }

    fun isDynamicLink(uri: URI, hosts: Set<String>): Boolean {
        if (uri.scheme != "https" && uri.scheme != "http") return false
        val host = (uri.host ?: "").lowercase()
        if (host.isEmpty()) return false
        val path = uri.path ?: ""
        if (path.isEmpty() || path == "/") return false
        if (wellKnown.any { path.startsWith(it) }) return false
        if (hosts.isNotEmpty()) {
            return hosts.any { host == it.lowercase() || host.endsWith(".$it") }
        }
        return path.trim('/').isNotEmpty()
    }

    fun clickIdFrom(uri: URI): String? {
        return queryValue(uri, "dl_cid") ?: queryValue(uri, "click_id")
    }

    fun queryValue(uri: URI, key: String): String? {
        val raw = uri.rawQuery ?: uri.query ?: return null
        raw.split("&").forEach { part ->
            val eq = part.indexOf('=')
            val k = if (eq >= 0) part.substring(0, eq) else part
            if (k == key) {
                val v = if (eq >= 0) part.substring(eq + 1) else ""
                return try {
                    URLDecoder.decode(v, "UTF-8")
                } catch (_: Exception) {
                    v
                }.ifEmpty { null }
            }
        }
        return null
    }

    fun withResolveQuery(
        uri: URI,
        platform: String,
        deferred: Boolean,
        match: String,
        clickId: String?,
        sdkVersion: String,
        firstOpen: Boolean,
    ): URI {
        val extra = linkedMapOf(
            "format" to "json",
            "platform" to platform,
            "deferred" to if (deferred) "1" else "0",
            "match" to match,
            "sdk" to "android",
            "sdk_version" to sdkVersion,
            "first_open" to if (firstOpen) "1" else "0",
        )
        if (!clickId.isNullOrBlank()) extra["click_id"] = clickId
        val existing = uri.rawQuery?.split("&")?.filter { part ->
            val k = part.substringBefore("=")
            k.isNotEmpty() && k !in extra && k != "format"
        } ?: emptyList()
        val all = extra.map { "${it.key}=${it.value}" } + existing
        val scheme = uri.scheme ?: "https"
        val host = uri.host ?: return uri
        val path = uri.path ?: "/"
        return URI(scheme, host, path, all.joinToString("&"), null)
    }

    fun extractHttps(raw: String): URI? {
        val start = raw.indexOf("https://").takeIf { it >= 0 } ?: raw.indexOf("http://")
        if (start < 0) return null
        var end = raw.length
        for (i in start until raw.length) {
            val c = raw[i]
            if (c.isWhitespace() || c == '"' || c == '\'') {
                end = i
                break
            }
        }
        return try {
            URI(raw.substring(start, end))
        } catch (_: Exception) {
            null
        }
    }
}
