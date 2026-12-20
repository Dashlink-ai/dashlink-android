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

    private val validateIo = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dashlink-sdk-validate").apply { isDaemon = true }
    }

    private val createIo = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dashlink-sdk-create").apply { isDaemon = true }
    }

    private val linkStore = LinkStore(object : LinkStore.KeyValueStorage {
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putString(key: String, value: String) {
            prefs.edit().putString(key, value).apply()
        }
        override fun remove(key: String) {
            prefs.edit().remove(key).apply()
        }
    })

    @Volatile
    private var hosts: Set<String> = emptySet()

    init {
        probabilisticMatchingEnabledOverride?.let { overrideValue ->
            prefs.edit().putBoolean(KEY_PROB_MATCH_ENABLED, overrideValue).apply()
        }
    }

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
        val normalized = hosts.map { it.lowercase() }.toSet()
        this.hosts = normalized
        DashlinkLogger.info("hosts set: count=${normalized.size} hosts=${normalized.sorted().joinToString(",")}")
        return this
    }

    /**
     * Resolve a live App Link tap, or recover a deferred link from Play
     * Install Referrer on first open.
     *
     * If [intent] already carries a Dashlink https URL, that wins and deferred
     * recovery is skipped. Null [PendingDynamicLink] means nothing to navigate.
     *
     * Every non-null resolved link is persisted locally for [getFirstLink] and
     * [getLatestLink].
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

    /**
     * Validate this app's Dashlink integration (API key, hosts, manifest intent-filters,
     * App Links domain verification on API 31+, `assetlinks.json` package and signing
     * certificate SHA-256, `/_dl/validate` server key and feature flags, and network
     * reachability).
     *
     * Debug-only diagnostic aid: never publishes `app_open` or `deferred_open` analytics.
     * Checks run in parallel with a 5 s per-check timeout and <= 10 s total timeout.
     */
    fun validateIntegration(): DashlinkTask<ValidationReport> {
        val task = DashlinkTask<ValidationReport>()
        val hostsSnapshot = hosts
        val keySnapshot = apiKey
        validateIo.execute {
            try {
                DashlinkLogger.info("validateIntegration: start hosts=${hostsSnapshot.size}")
                val validator = validatorFactory(appContext)
                val report = validator.validate(keySnapshot, hostsSnapshot)
                DashlinkLogger.info(
                    "validateIntegration: finish passed=${report.passed} checks=" +
                        report.checks.joinToString(",") { "${it.id}=${it.status}" },
                )
                task.complete(report)
            } catch (e: Exception) {
                DashlinkLogger.error("validateIntegration: failed error=${e.message}")
                task.fail(if (e is DashlinkException) e else DashlinkException(e.message ?: "validation failed", e))
            }
        }
        return task
    }

    /**
     * Return the first non-null [PendingDynamicLink] resolved on this install,
     * persisted locally across app restarts, or null if none has been resolved
     * (or since [clearStoredLinks]).
     */
    fun getFirstLink(): PendingDynamicLink? = linkStore.getFirstLink()

    /**
     * Return the most recent non-null [PendingDynamicLink] resolved on this
     * install, persisted locally across app restarts, or null if none has been
     * resolved (or since [clearStoredLinks]).
     */
    fun getLatestLink(): PendingDynamicLink? = linkStore.getLatestLink()

    /**
     * Clear the locally persisted first and latest resolved links.
     *
     * Both [getFirstLink] and [getLatestLink] return null after this call;
     * a subsequent non-null resolve repopulates both first and latest.
     */
    fun clearStoredLinks() {
        linkStore.clear()
    }

    /**
     * Whether probabilistic matching signals (`Accept-Language` and
     * `X-DL-Install-Age` on the first-open deterministic resolve) are enabled.
     * Defaults to `true` on Android and is persisted locally.
     */
    fun isProbabilisticMatchingEnabled(): Boolean {
        return probabilisticMatchingEnabledOverride ?: prefs.getBoolean(KEY_PROB_MATCH_ENABLED, true)
    }

    /**
     * Create a Dynamic Link from inside the app (Phase 2 G4) using the configured
     * `dlk_sdk_` key. The key must be create-enabled in the Dashlink dashboard.
     *
     * Sends `POST {apiBaseUrl}/api/v1/sdk/create_link` with `X-API-Key` and a
     * SDK-generated `Idempotency-Key` (one per call, reused on the at most 2 retries
     * of transient network / 5xx failures). Fails with [DashlinkCreateLinkException]
     * carrying the server `error.code` (e.g. `unauthorized`, `scope_missing`,
     * `sdk_create_disabled`, `key_owner_invalid`, `subscription_required`,
     * `quota_exceeded`, `allow_list_empty`, `domain_not_allowed`, `rate_limited` with
     * [DashlinkCreateLinkException.retryAfterSeconds]) or `network` when offline.
     */
    fun createLink(options: CreateLinkOptions): DashlinkTask<CreatedLink> {
        val task = DashlinkTask<CreatedLink>()
        val keySnapshot = apiKey
        createIo.execute {
            try {
                if (!keySnapshot.trim().startsWith("dlk_sdk_")) {
                    throw DashlinkCreateLinkException(
                        DashlinkCreateLinkException.CODE_NOT_CONFIGURED,
                        "createLink requires a configured Dynamic Link SDK key (prefix dlk_sdk_)",
                    )
                }
                task.complete(CreateLinkClient.create(keySnapshot, options))
            } catch (e: Exception) {
                if (e !is DashlinkCreateLinkException) {
                    DashlinkLogger.error("createLink finish: status=error error=${e.javaClass.simpleName}")
                }
                task.fail(
                    if (e is DashlinkException) e
                    else DashlinkCreateLinkException(
                        DashlinkCreateLinkException.CODE_NETWORK,
                        "createLink failed (${e.javaClass.simpleName})",
                        cause = e,
                    ),
                )
            }
        }
        return task
    }

    private fun resolve(intent: Intent?): PendingDynamicLink? {
        val pending = recovery.resolve(intent?.data?.toString(), hosts)
        if (pending != null) {
            linkStore.record(pending)
        }
        return pending
    }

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
        val extraHeaders = FirstOpenSignals.buildHeadersForAndroid(
            context = appContext,
            firstOpen = firstOpen,
            clickId = clickId,
            probabilisticMatchingEnabled = isProbabilisticMatchingEnabled(),
        )
        DashlinkLogger.debug(
            "resolve start: url=${DashlinkLogger.sanitizeUrl(uri)} match=$match deferred=$deferred firstOpen=$firstOpen",
        )
        val lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                val response = ResolveClient.fetchWithStatus(request, apiKey, extraHeaders)
                val pending = PendingDynamicLink.fromJsonObject(
                    json = response.body,
                    shortUrl = uri.toString(),
                    isFirstOpen = firstOpen,
                )
                DashlinkLogger.info(
                    "resolve finish: status=${response.statusCode} outcome=${pending.outcome} " +
                        "match_type=${pending.matchType} click_id=${pending.clickId}",
                )
                return pending
            } catch (e: Exception) {
                val status = (e as? DashlinkHttpException)?.statusCode?.toString() ?: "network_error"
                if (attempt == 0) {
                    DashlinkLogger.info("resolve retry: attempt=1 status=$status error=${e.javaClass.simpleName}")
                } else {
                    DashlinkLogger.error("resolve finish: status=$status error=${e.javaClass.simpleName}")
                    throw e
                }
            }
        }
        throw lastError ?: DashlinkException("JSON resolve failed")
    }

    private fun markDeferredConsumed() {
        prefs.edit().putBoolean(KEY_DEFERRED_CONSUMED, true).apply()
    }

    private fun persistProbabilisticMatchingEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PROB_MATCH_ENABLED, enabled).apply()
    }

    companion object {
        /** Published SDK version (from [BuildConfig.SDK_VERSION]). */
        @JvmStatic
        val SDK_VERSION: String
            get() = BuildConfig.SDK_VERSION

        private const val PREFS = "ai.dashlink.sdk"
        private const val KEY_DEFERRED_CONSUMED = "deferred_consumed"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_PROB_MATCH_ENABLED = "prob_match_enabled"

        @Volatile
        private var instance: Dashlink? = null

        @Volatile
        private var probabilisticMatchingEnabledOverride: Boolean? = null

        @Volatile
        internal var validatorFactory: (Context) -> IntegrationValidator = { ctx ->
            IntegrationValidator(IntegrationValidator.AndroidEnvironment(ctx))
        }

        /**
         * Enable or adjust SDK diagnostic logging.
         *
         * Off ([LogLevel.NONE]) by default. When enabled, logs are written to Android Logcat
         * under tag `Dashlink` and forwarded to any handler registered via [setLogHandler].
         * API keys are always masked.
         */
        @JvmStatic
        @JvmOverloads
        fun enableLogging(level: LogLevel = LogLevel.DEBUG) {
            DashlinkLogger.level = level
        }

        /**
         * Register (or clear with `null`) an optional callback that receives Dashlink log lines
         * whenever logging is enabled. Exceptions thrown by [handler] are swallowed.
         */
        @JvmStatic
        fun setLogHandler(handler: ((LogLevel, String) -> Unit)?) {
            DashlinkLogger.handler = handler
        }

        /**
         * Override the SDK API base URL used by [createLink]. Defaults to
         * `https://api.dashlink.ai`. Testing/staging only (e.g. `https://stagingapi.dashlink.ai`).
         */
        @JvmStatic
        fun setApiBaseUrl(url: String) {
            CreateLinkClient.updateApiBaseUrl(url)
        }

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
            DashlinkLogger.info("configure: key=${DashlinkLogger.maskApiKey(key)}")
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

        /**
         * Enable or disable probabilistic matching signals on Android.
         *
         * Defaults to `true` and is persisted locally. Call before the first
         * [getDynamicLink] so the first-open resolve omits `Accept-Language`
         * and `X-DL-Install-Age` when set to `false`.
         *
         * If called before any [Dashlink] instance is initialized (before
         * [configure] or [getInstance]), the value is held as an in-memory
         * override and persisted when the instance is next initialized; it is
         * lost if the process dies before that. Use
         * [setProbabilisticMatchingEnabled] with a `Context` to persist
         * immediately before initialization.
         */
        @JvmStatic
        fun setProbabilisticMatchingEnabled(enabled: Boolean) {
            probabilisticMatchingEnabledOverride = enabled
            instance?.persistProbabilisticMatchingEnabled(enabled)
        }

        /**
         * Overload accepting [Context] to persist the setting immediately even
         * before [configure] or [getInstance] is called.
         */
        @JvmStatic
        fun setProbabilisticMatchingEnabled(context: Context, enabled: Boolean) {
            probabilisticMatchingEnabledOverride = enabled
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PROB_MATCH_ENABLED, enabled)
                .apply()
        }

        /** Exposed for tests. */
        internal fun resetForTests() {
            instance = null
            probabilisticMatchingEnabledOverride = null
            DashlinkLogger.reset()
            CreateLinkClient.resetForTests()
            validatorFactory = { ctx ->
                IntegrationValidator(IntegrationValidator.AndroidEnvironment(ctx))
            }
        }
    }
}

/** Optional Application helper so hosts are set before the first Activity. */
fun Dashlink.navigateToPending(pending: PendingDynamicLink?, onUrl: (Uri) -> Unit) {
    val url = pending?.appUrl?.takeIf { it.isNotBlank() } ?: return
    onUrl(Uri.parse(url))
}
