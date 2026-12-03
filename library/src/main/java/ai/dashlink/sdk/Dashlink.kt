package ai.dashlink.sdk

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import java.net.URI
import java.util.concurrent.Executors

/**
 * Dashlink Android SDK.
 *
 * Routing (App Links) does not require this library. Deferred recovery after a
 * Play Store install does: [getDynamicLink] reads Play Install Referrer on
 * first open, JSON-resolves the pending short URL, and joins that open to the
 * original tap via `click_id`.
 *
 * ```
 * Dashlink.configure(this, "dlk_sdk_…")
 * Dashlink.getInstance(this).getDynamicLink(intent)
 *     .addOnSuccessListener { pending ->
 *         pending?.appUrl?.let { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
 *     }
 * ```
 */
class Dashlink private constructor(context: Context, private val apiKey: String) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dashlink-sdk").apply { isDaemon = true }
    }

    @Volatile
    private var hosts: Set<String> = emptySet()

    fun setDynamicLinkHosts(hosts: Collection<String>): Dashlink {
        this.hosts = hosts.map { it.lowercase() }.toSet()
        return this
    }

    /**
     * Resolve a live App Link tap, or recover a deferred link from Play
     * Install Referrer on first open.
     *
     * If [intent] already carries a Dashlink https URL, that wins and deferred
     * recovery is skipped. Null [PendingDynamicLink] means nothing to navigate
     * (first open with an empty referrer reports `deferred_miss` when a short
     * URL was still recoverable as a host-only miss is not joinable).
     */
    fun getDynamicLink(intent: Intent?): DashlinkTask<PendingDynamicLink?> {
        val task = DashlinkTask<PendingDynamicLink?>()
        io.execute {
            try {
                task.complete(resolve(intent))
            } catch (e: Exception) {
                task.fail(if (e is DashlinkException) e else DashlinkException(e.message ?: "resolve failed", e))
            }
        }
        return task
    }

    private fun resolve(intent: Intent?): PendingDynamicLink? {
        val incoming = intent?.data?.toString()?.let { LinkParser.parseUri(it) }
        if (incoming != null && LinkParser.isDynamicLink(incoming, hosts)) {
            return resolveRemote(
                incoming,
                deferred = false,
                match = "direct",
                firstOpen = false,
            )
        }

        if (prefs.getBoolean(KEY_DEFERRED_CONSUMED, false)) {
            return null
        }

        val referrer = PlayReferrer.readOnce(appContext)
        val fromReferrer = LinkParser.referrerToUri(referrer)
        if (fromReferrer != null && LinkParser.isDynamicLink(fromReferrer, hosts)) {
            val pending = resolveRemote(
                fromReferrer,
                deferred = true,
                match = "referrer",
                firstOpen = true,
            )
            markDeferredConsumed()
            return pending
        }

        // First open, nothing recoverable. Mark consumed so we never re-fire.
        markDeferredConsumed()
        return null
    }

    private fun resolveRemote(
        uri: URI,
        deferred: Boolean,
        match: String,
        firstOpen: Boolean,
    ): PendingDynamicLink {
        val clickId = LinkParser.clickIdFrom(uri)
        val request = LinkParser.withResolveQuery(
            uri = uri,
            platform = "android",
            deferred = deferred,
            match = match,
            clickId = clickId,
            sdkVersion = BuildConfig.SDK_VERSION,
            firstOpen = firstOpen,
        )
        val lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                val fields = ResolveClient.fetch(request, apiKey)
                return PendingDynamicLink.fromJson(fields, shortUrl = uri.toString())
            } catch (e: Exception) {
                if (attempt == 1) throw e
            }
        }
        throw lastError ?: DashlinkException("JSON resolve failed")
    }

    private fun markDeferredConsumed() {
        prefs.edit().putBoolean(KEY_DEFERRED_CONSUMED, true).apply()
    }

    companion object {
        /** Published SDK version (from [BuildConfig.SDK_VERSION]). */
        @JvmStatic
        val SDK_VERSION: String
            get() = BuildConfig.SDK_VERSION

        private const val PREFS = "ai.dashlink.sdk"
        private const val KEY_DEFERRED_CONSUMED = "deferred_consumed"
        private const val KEY_API_KEY = "api_key"

        @Volatile
        private var instance: Dashlink? = null

        /**
         * Persist a Dynamic Link API key (`dlk_sdk_…`) before [getInstance]
         * or [getDynamicLink]. REST keys (`dlk_live_`) are rejected.
         */
        @JvmStatic
        fun configure(context: Context, apiKey: String) {
            val key = normalizeSdkApiKey(apiKey)
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_API_KEY, key)
                .apply()
            synchronized(this) {
                instance = Dashlink(context, key)
            }
        }

        @JvmStatic
        fun getInstance(context: Context): Dashlink {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val stored = context.applicationContext
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_API_KEY, null)
                    ?: throw DashlinkException(
                        "Call Dashlink.configure(context, apiKey) before getInstance"
                    )
                return Dashlink(context, normalizeSdkApiKey(stored)).also { instance = it }
            }
        }

        /** Exposed for tests. */
        internal fun resetForTests() {
            instance = null
        }
    }
}

/** Optional Application helper so hosts are set before the first Activity. */
fun Dashlink.navigateToPending(pending: PendingDynamicLink?, onUrl: (Uri) -> Unit) {
    val url = pending?.appUrl?.takeIf { it.isNotBlank() } ?: return
    onUrl(Uri.parse(url))
}
