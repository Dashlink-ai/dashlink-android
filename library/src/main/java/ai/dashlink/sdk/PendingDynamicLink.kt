package ai.dashlink.sdk

/**
 * Resolved Dynamic Link payload returned by [Dashlink.getDynamicLink].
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
) {
    companion object {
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
            )
        }
    }
}
