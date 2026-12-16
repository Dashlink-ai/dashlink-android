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
 * original tap via `click_id`. When the referrer holds no Dashlink short URL,
 * the first open reports one `deferred_miss` instead.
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

    private val missIo = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dashlink-sdk-miss").apply { isDaemon = true }
    }

    @Volatile
    private var hosts: Set<String> = emptySet()

    private val recovery = DeferredRecovery(
        store = object : DeferredRecovery.FlagStore {
            override fun isConsumed(): Boolean = prefs.getBoolean(KEY_DEFERRED_CONSUMED, false)
            override fun markConsumed() = markDeferredConsumed()
        },
        readReferrer = { PlayReferrer.readOnce(appContext) },
        resolveRemote = { uri, deferred, match, firstOpen -> resolveRemote(uri, deferred, match, firstOpen) },
        reportMiss = { reason -> reportMiss(reason) },
    )

    fun setDynamicLinkHosts(hosts: Collection<String>): Dashlink {
        this.hosts = hosts.map { it.lowercase() }.toSet()
        return this
    }

    /**
     * Resolve a live App Link tap, or recover a deferred link from Play
     * Install Referrer on first open.
     *
     * If [intent] already carries a Dashlink https URL, that wins and deferred
     * recovery is skipped. Null [PendingDynamicLink] means nothing to navigate.
     *
     * On the first open after install, if the Install Referrer holds no
     * Dashlink short URL, the SDK sends exactly one `deferred_miss` report
     * (`POST https://<first Dynamic Link host, else dshl.in>/_dl/deferred-miss`
     * with `reason=no_referrer`; no click id, no device identifiers) and still
     * returns null. It is never sent on later opens, when the app was opened by
     * a link, or after a successful recovery.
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

    private fun resolve(intent: Intent?): PendingDynamicLink? =
        recovery.resolve(intent?.data?.toString(), hosts)

    /** Fire-and-forget: never blocks or fails [getDynamicLink]. */
    private fun reportMiss(reason: String) {
        val uri = MissReporter.missUri(hosts, reason, BuildConfig.SDK_VERSION)
        missIo.execute {
            try {
                MissReporter.send(uri, apiKey)
            } catch (_: Exception) {
            }
        }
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
