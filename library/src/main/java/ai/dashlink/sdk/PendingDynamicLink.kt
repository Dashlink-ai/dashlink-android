package ai.dashlink.sdk

import org.json.JSONObject

/**
 * Resolved Dynamic Link payload returned by [Dashlink.getDynamicLink],
 * [Dashlink.getFirstLink], and [Dashlink.getLatestLink].
 *
 * Fields match the JSON resolve contract (`GET /{back_half}?format=json`).
 */
data class PendingDynamicLink(
    val appUrl: String,
    val destinationUrl: String? = null,
    val fallbackUrl: String? = null,
    val clickId: String? = null,
    val isDeferred: Boolean = false,
    val matchType: String? = null,
    val outcome: String? = null,
    val utmSource: String? = null,
    val utmMedium: String? = null,
    val utmCampaign: String? = null,
    val shortUrl: String? = null,
    val utmTerm: String? = null,
    val utmContent: String? = null,
    val utmId: String? = null,
    val isFirstOpen: Boolean = false,
    val deepLinkValue: String? = null,
    val params: Map<String, String> = emptyMap(),
    val matchConfidence: Float? = null,
) {
    /**
     * Binary-compatible 11-parameter constructor matching SDK 1.0.x, so Java
     * callers compiled against 1.0.x keep linking. New fields take their defaults.
     */
    @Deprecated(level = DeprecationLevel.HIDDEN, message = "Binary compatibility for 1.0.x Java callers")
    constructor(
        appUrl: String,
        destinationUrl: String?,
        fallbackUrl: String?,
        clickId: String?,
        isDeferred: Boolean,
        matchType: String?,
        outcome: String?,
        utmSource: String?,
        utmMedium: String?,
        utmCampaign: String?,
        shortUrl: String?,
    ) : this(
        appUrl = appUrl,
        destinationUrl = destinationUrl,
        fallbackUrl = fallbackUrl,
        clickId = clickId,
        isDeferred = isDeferred,
        matchType = matchType,
        outcome = outcome,
        utmSource = utmSource,
        utmMedium = utmMedium,
        utmCampaign = utmCampaign,
        shortUrl = shortUrl,
    )

    internal fun toJsonObject(): JSONObject {
        val json = JSONObject()
        json.put("app_url", appUrl)
        destinationUrl?.let { json.put("destination_url", it) }
        fallbackUrl?.let { json.put("fallback_url", it) }
        clickId?.let { json.put("click_id", it) }
        json.put("is_deferred", if (isDeferred) "1" else "0")
        matchType?.let { json.put("match_type", it) }
        outcome?.let { json.put("outcome", it) }
        utmSource?.let { json.put("utm_source", it) }
        utmMedium?.let { json.put("utm_medium", it) }
        utmCampaign?.let { json.put("utm_campaign", it) }
        shortUrl?.let { json.put("short_url", it) }
        utmTerm?.let { json.put("utm_term", it) }
        utmContent?.let { json.put("utm_content", it) }
        utmId?.let { json.put("utm_id", it) }
        json.put("is_first_open", isFirstOpen)
        deepLinkValue?.let { json.put("deep_link_value", it) }
        val paramsJson = JSONObject()
        params.forEach { (k, v) -> paramsJson.put(k, v) }
        json.put("params", paramsJson)
        matchConfidence?.let { json.put("match_confidence", it.toDouble()) }
        return json
    }

    companion object {
        /**
         * Parse a structured JSON resolve response (`GET /{back_half}?format=json`).
         *
         * Preserves nested `params` key-values (including Unicode and emoji) and
         * defaults missing optional fields cleanly for compatibility with older edges.
         */
        fun fromJsonObject(
            json: JSONObject,
            shortUrl: String? = null,
            isFirstOpen: Boolean = false,
        ): PendingDynamicLink {
            val destinationUrl = optNullableString(json, "destination_url")
            val appUrl = optNonEmptyString(json, "app_url") ?: destinationUrl.orEmpty()
            val resolvedShortUrl = shortUrl ?: optNonEmptyString(json, "short_url")
            return PendingDynamicLink(
                appUrl = appUrl,
                destinationUrl = destinationUrl,
                fallbackUrl = optNullableString(json, "fallback_url"),
                clickId = optNonEmptyString(json, "click_id"),
                isDeferred = parseBooleanField(json.opt("is_deferred")),
                matchType = optNonEmptyString(json, "match_type"),
                outcome = optNonEmptyString(json, "outcome"),
                utmSource = optNonEmptyString(json, "utm_source"),
                utmMedium = optNonEmptyString(json, "utm_medium"),
                utmCampaign = optNonEmptyString(json, "utm_campaign"),
                shortUrl = resolvedShortUrl,
                utmTerm = optNonEmptyString(json, "utm_term"),
                utmContent = optNonEmptyString(json, "utm_content"),
                utmId = optNonEmptyString(json, "utm_id"),
                isFirstOpen = isFirstOpen,
                deepLinkValue = optNonEmptyString(json, "deep_link_value"),
                params = parseParams(json.optJSONObject("params")),
                matchConfidence = parseFloatField(json.opt("match_confidence")),
            )
        }

        /**
         * Backwards-compatible parser from a flat string map. Prefer [fromJsonObject]
         * so structured `params` maps are preserved.
         */
        fun fromJson(fields: Map<String, String>, shortUrl: String? = null): PendingDynamicLink {
            return PendingDynamicLink(
                appUrl = fields["app_url"].orEmpty().ifEmpty { fields["destination_url"].orEmpty() },
                destinationUrl = fields["destination_url"],
                fallbackUrl = fields["fallback_url"],
                clickId = fields["click_id"]?.ifEmpty { null },
                isDeferred = fields["is_deferred"] == "1" || fields["is_deferred"] == "true",
                matchType = fields["match_type"]?.ifEmpty { null },
                outcome = fields["outcome"]?.ifEmpty { null },
                utmSource = fields["utm_source"]?.ifEmpty { null },
                utmMedium = fields["utm_medium"]?.ifEmpty { null },
                utmCampaign = fields["utm_campaign"]?.ifEmpty { null },
                shortUrl = shortUrl,
                utmTerm = fields["utm_term"]?.ifEmpty { null },
                utmContent = fields["utm_content"]?.ifEmpty { null },
                utmId = fields["utm_id"]?.ifEmpty { null },
                deepLinkValue = fields["deep_link_value"]?.ifEmpty { null },
                matchConfidence = fields["match_confidence"]?.toFloatOrNull(),
            )
        }

        internal fun fromStoredJson(raw: String): PendingDynamicLink? {
            return try {
                val json = JSONObject(raw)
                val storedFirstOpen = parseBooleanField(json.opt("is_first_open"))
                fromJsonObject(json, shortUrl = optNonEmptyString(json, "short_url"), isFirstOpen = storedFirstOpen)
            } catch (_: Exception) {
                null
            }
        }

        private fun optNullableString(json: JSONObject, key: String): String? {
            if (!json.has(key) || json.isNull(key)) return null
            return json.optString(key, "")
        }

        private fun optNonEmptyString(json: JSONObject, key: String): String? {
            if (!json.has(key) || json.isNull(key)) return null
            return json.optString(key, "").ifEmpty { null }
        }

        private fun parseBooleanField(raw: Any?): Boolean = when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() == 1
            is String -> raw == "1" || raw.equals("true", ignoreCase = true)
            else -> false
        }

        private fun parseFloatField(raw: Any?): Float? = when (raw) {
            null, JSONObject.NULL -> null
            is Number -> raw.toFloat().takeIf { !it.isNaN() && !it.isInfinite() }
            is String -> raw.toFloatOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }
            else -> null
        }

        private fun parseParams(obj: JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            val out = linkedMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (!obj.isNull(key)) {
                    out[key] = obj.optString(key, "")
                }
            }
            return if (out.isEmpty()) emptyMap() else out
        }
    }
}
