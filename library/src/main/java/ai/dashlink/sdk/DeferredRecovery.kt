package ai.dashlink.sdk

import java.net.URI

/**
 * First-open deferred recovery from Play Install Referrer.
 *
 * Kept free of Android types so the once-per-install rules can be unit-tested
 * on the JVM. [Dashlink] wires it to SharedPreferences, Play Install Referrer,
 * the JSON resolve call and the miss report.
 */
internal class DeferredRecovery(
    private val store: FlagStore,
    private val readReferrer: () -> String?,
    private val resolveRemote: (uri: URI, deferred: Boolean, match: String, firstOpen: Boolean) -> PendingDynamicLink,
    private val reportMiss: (reason: String) -> Unit,
) {
    interface FlagStore {
        fun isConsumed(): Boolean
        fun markConsumed()
    }

    fun resolve(intentData: String?, hosts: Set<String>): PendingDynamicLink? {
        val incoming = intentData?.let { LinkParser.parseUri(it) }
        if (incoming != null && LinkParser.isDynamicLink(incoming, hosts)) {
            DashlinkLogger.debug("deferred path: direct (skipping deferred recovery)")
            return resolveRemote(incoming, false, "direct", false)
        }

        if (store.isConsumed()) {
            DashlinkLogger.debug("deferred path: none (already consumed)")
            return null
        }

        val referrer = readReferrer()
        val fromReferrer = LinkParser.referrerToUri(referrer)
        if (fromReferrer != null && LinkParser.isDynamicLink(fromReferrer, hosts)) {
            DashlinkLogger.info("deferred path: referrer")
            val pending = resolveRemote(fromReferrer, true, "referrer", true)
            store.markConsumed()
            DashlinkLogger.debug("consume decision: marked consumed after referrer resolve")
            return pending
        }

        // First open and no Dashlink short URL in the referrer (none at all,
        // an organic Play referrer, or a foreign URL). Mark consumed so this
        // never re-fires, then report one deferred_miss unless the app was
        // opened by a link.
        DashlinkLogger.info("deferred path: none (no Dashlink referrer)")
        store.markConsumed()
        DashlinkLogger.debug("consume decision: marked consumed (no referrer)")
        if (intentData.isNullOrBlank()) {
            DashlinkLogger.debug("deferred miss: reporting reason=$REASON_NO_REFERRER")
            reportMiss(REASON_NO_REFERRER)
        }
        return null
    }

    companion object {
        const val REASON_NO_REFERRER = "no_referrer"
    }
}
