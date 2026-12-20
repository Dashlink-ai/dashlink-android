package ai.dashlink.sdk

import android.annotation.TargetApi
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Debug-only integration validator backing [Dashlink.validateIntegration].
 *
 * Runs local Android and remote edge checks in parallel with a 5 s per-check
 * timeout and a <= 10 s overall budget. Never publishes analytics.
 */
internal class IntegrationValidator(
    private val environment: Environment,
    private val httpClient: HttpClient = UrlConnectionHttpClient(),
    private val perCheckTimeoutMs: Long = PER_CHECK_TIMEOUT_MS,
    private val totalTimeoutMs: Long = TOTAL_TIMEOUT_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    interface Environment {
        val packageName: String
        val sdkInt: Int
        fun hasHttpsViewIntentFilter(host: String): Boolean
        fun isDomainVerifiedApi31(host: String): Boolean
        fun signingCertSha256Fingerprints(): Set<String>
    }

    sealed class HttpResult {
        data class Response(
            val statusCode: Int,
            val contentType: String?,
            val body: String,
        ) : HttpResult()

        data class Failure(
            val message: String,
            val cause: Throwable? = null,
        ) : HttpResult()
    }

    interface HttpClient {
        fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpResult
        fun headOrGet(url: String, timeoutMs: Int): HttpResult
    }

    private data class ServerValidationOutcome(
        val keyCheck: ValidationCheck,
        val featuresCheck: ValidationCheck,
        val serverCreateEnabled: Boolean,
        val serverProbabilisticEnabled: Boolean,
    )

    fun validate(apiKey: String?, configuredHosts: Set<String>): ValidationReport {
        val normalizedHosts = configuredHosts
            .map { normalizeHost(it) }
            .filter { it.isNotEmpty() }
            .sorted()
        val deadlineMs = clockMs() + totalTimeoutMs
        val executor = Executors.newFixedThreadPool(6) { r ->
            Thread(r, "dashlink-validate").apply { isDaemon = true }
        }
        try {
            val keyCheck = checkKeyPresent(apiKey)

            val intentFuture = executor.submit(Callable { checkManifestIntentFilter(normalizedHosts) })
            val domainFuture = executor.submit(Callable { checkDomainVerified(normalizedHosts) })
            val assocFuture = executor.submit(Callable { checkAssociationFile(normalizedHosts) })
            val serverFuture = executor.submit(Callable { checkServer(apiKey, keyCheck.status == CheckStatus.PASS, normalizedHosts) })
            val networkFuture = executor.submit(Callable { checkNetwork(normalizedHosts) })

            val intentCheck = awaitFuture(
                future = intentFuture,
                deadlineMs = deadlineMs,
                timeoutCheck = ValidationCheck(
                    id = ID_MANIFEST_INTENT_FILTER,
                    status = CheckStatus.WARN,
                    message = "Intent-filter check timed out",
                    fix = "Retry validateIntegration() and verify AndroidManifest.xml https ACTION_VIEW intent-filters.",
                ),
            )
            val domainCheck = awaitFuture(
                future = domainFuture,
                deadlineMs = deadlineMs,
                timeoutCheck = ValidationCheck(
                    id = ID_DOMAIN_VERIFIED,
                    status = CheckStatus.WARN,
                    message = "Domain verification check timed out",
                    fix = "Retry validateIntegration() or check App Links status with adb shell pm get-app-links.",
                ),
            )
            val assocCheck = awaitFuture(
                future = assocFuture,
                deadlineMs = deadlineMs,
                timeoutCheck = ValidationCheck(
                    id = ID_ASSOCIATION_FILE,
                    status = CheckStatus.WARN,
                    message = "assetlinks.json check timed out",
                    fix = "Check network connectivity and ensure https://<host>/.well-known/assetlinks.json responds within 5 s.",
                ),
            )
            val serverOutcome = awaitFuture(
                future = serverFuture,
                deadlineMs = deadlineMs,
                timeoutCheck = ServerValidationOutcome(
                    keyCheck = ValidationCheck(
                        id = ID_SERVER_KEY,
                        status = CheckStatus.WARN,
                        message = "Server key validation timed out",
                        fix = "Check network connectivity to your Dynamic Link host and retry validateIntegration().",
                    ),
                    featuresCheck = ValidationCheck(
                        id = ID_SERVER_FEATURES,
                        status = CheckStatus.INFO,
                        message = "Server feature flags unavailable (timed out)",
                        fix = "Ensure your Dynamic Link host is reachable and retry validateIntegration().",
                    ),
                    serverCreateEnabled = false,
                    serverProbabilisticEnabled = false,
                ),
            )
            val networkCheck = awaitFuture(
                future = networkFuture,
                deadlineMs = deadlineMs,
                timeoutCheck = ValidationCheck(
                    id = ID_NETWORK,
                    status = CheckStatus.WARN,
                    message = "Network reachability check timed out",
                    fix = "Check internet connectivity, DNS, and firewall rules for your Dynamic Link host.",
                ),
            )

            val hostsCheck = checkHostsSet(
                hosts = normalizedHosts,
                serverCreateEnabled = serverOutcome.serverCreateEnabled,
                serverProbabilisticEnabled = serverOutcome.serverProbabilisticEnabled,
            )

            val checks = listOf(
                keyCheck,
                hostsCheck,
                intentCheck,
                domainCheck,
                assocCheck,
                serverOutcome.keyCheck,
                serverOutcome.featuresCheck,
                networkCheck,
            )
            val passed = checks.none { it.status == CheckStatus.FAIL }
            return ValidationReport(passed = passed, checks = checks)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun <T> awaitFuture(future: Future<T>, deadlineMs: Long, timeoutCheck: T): T {
        val remaining = (deadlineMs - clockMs()).coerceAtLeast(1L)
        val waitMs = minOf(perCheckTimeoutMs, remaining)
        return try {
            future.get(waitMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            timeoutCheck
        } catch (_: Exception) {
            future.cancel(true)
            timeoutCheck
        }
    }

    private fun checkKeyPresent(apiKey: String?): ValidationCheck {
        val trimmed = apiKey?.trim().orEmpty()
        return if (trimmed.startsWith("dlk_sdk_") && trimmed.length > "dlk_sdk_".length) {
            ValidationCheck(
                id = ID_KEY_PRESENT,
                status = CheckStatus.PASS,
                message = "Dynamic Link API key configured (${DashlinkLogger.maskApiKey(trimmed)})",
                fix = null,
            )
        } else {
            ValidationCheck(
                id = ID_KEY_PRESENT,
                status = CheckStatus.FAIL,
                message = "API key is missing or does not start with 'dlk_sdk_'",
                fix = "Call Dashlink.configure(context, \"dlk_sdk_...\") with a Dynamic Link SDK key from the Dashlink dashboard.",
            )
        }
    }

    private fun checkHostsSet(
        hosts: List<String>,
        serverCreateEnabled: Boolean,
        serverProbabilisticEnabled: Boolean,
    ): ValidationCheck {
        if (hosts.isNotEmpty()) {
            return ValidationCheck(
                id = ID_HOSTS_SET,
                status = CheckStatus.PASS,
                message = "Configured ${hosts.size} Dynamic Link host(s): ${hosts.joinToString(", ")}",
                fix = null,
            )
        }
        return if (serverCreateEnabled || serverProbabilisticEnabled) {
            ValidationCheck(
                id = ID_HOSTS_SET,
                status = CheckStatus.FAIL,
                message = "No Dynamic Link hosts configured while server-side create or probabilistic matching is enabled",
                fix = "Call setDynamicLinkHosts(listOf(\"yourbrand.dshl.in\")) with your Dynamic Link domain.",
            )
        } else {
            ValidationCheck(
                id = ID_HOSTS_SET,
                status = CheckStatus.WARN,
                message = "No Dynamic Link hosts configured (any https URL will be matched)",
                fix = "Call setDynamicLinkHosts(listOf(\"yourbrand.dshl.in\")) to restrict link handling to your domains.",
            )
        }
    }

    private fun checkManifestIntentFilter(hosts: List<String>): ValidationCheck {
        if (hosts.isEmpty()) {
            return ValidationCheck(
                id = ID_MANIFEST_INTENT_FILTER,
                status = CheckStatus.WARN,
                message = "No Dynamic Link hosts configured to check manifest intent-filters",
                fix = "Call setDynamicLinkHosts(...) and declare an https ACTION_VIEW intent-filter in AndroidManifest.xml.",
            )
        }
        val missing = hosts.filter { host ->
            try {
                !environment.hasHttpsViewIntentFilter(host)
            } catch (_: Exception) {
                true
            }
        }
        return if (missing.isEmpty()) {
            ValidationCheck(
                id = ID_MANIFEST_INTENT_FILTER,
                status = CheckStatus.PASS,
                message = "Found https ACTION_VIEW intent-filter for all ${hosts.size} host(s)",
                fix = null,
            )
        } else {
            ValidationCheck(
                id = ID_MANIFEST_INTENT_FILTER,
                status = CheckStatus.FAIL,
                message = "No https ACTION_VIEW intent-filter found for host(s): ${missing.joinToString(", ")}",
                fix = "Add an <intent-filter android:autoVerify=\"true\"> with ACTION_VIEW, CATEGORY_DEFAULT, CATEGORY_BROWSABLE, and https host in AndroidManifest.xml.",
            )
        }
    }

    private fun checkDomainVerified(hosts: List<String>): ValidationCheck {
        if (environment.sdkInt < Build.VERSION_CODES.S) {
            return ValidationCheck(
                id = ID_DOMAIN_VERIFIED,
                status = CheckStatus.INFO,
                message = "verification state not readable below API 31",
                fix = "Test on Android 12+ (API 31+) or verify App Links manually with adb.",
            )
        }
        if (hosts.isEmpty()) {
            return ValidationCheck(
                id = ID_DOMAIN_VERIFIED,
                status = CheckStatus.WARN,
                message = "No Dynamic Link hosts configured to check App Links domain verification",
                fix = "Call setDynamicLinkHosts(...) with your Dynamic Link domains.",
            )
        }
        val unverified = hosts.filter { host ->
            try {
                !environment.isDomainVerifiedApi31(host)
            } catch (_: Exception) {
                true
            }
        }
        return if (unverified.isEmpty()) {
            ValidationCheck(
                id = ID_DOMAIN_VERIFIED,
                status = CheckStatus.PASS,
                message = "All ${hosts.size} host(s) are verified by Android App Links",
                fix = null,
            )
        } else {
            ValidationCheck(
                id = ID_DOMAIN_VERIFIED,
                status = CheckStatus.FAIL,
                message = "App Links domain not verified for host(s): ${unverified.joinToString(", ")}",
                fix = "Ensure android:autoVerify=\"true\" and a valid /.well-known/assetlinks.json, then run adb shell pm verify-app-links --re-verify ${environment.packageName}.",
            )
        }
    }

    private fun checkAssociationFile(hosts: List<String>): ValidationCheck {
        if (hosts.isEmpty()) {
            return ValidationCheck(
                id = ID_ASSOCIATION_FILE,
                status = CheckStatus.WARN,
                message = "No Dynamic Link hosts configured to verify assetlinks.json",
                fix = "Call setDynamicLinkHosts(...) with your Dynamic Link domains.",
            )
        }
        val pkg = environment.packageName
        val appCerts = try {
            environment.signingCertSha256Fingerprints()
                .map { normalizeFingerprint(it) }
                .filter { it.isNotEmpty() }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }

        val unreachable = mutableListOf<String>()
        val missingPackage = mutableListOf<String>()
        val certMismatch = mutableListOf<String>()
        val invalidFile = mutableListOf<String>()

        for (host in hosts) {
            val url = "https://$host/.well-known/assetlinks.json"
            when (val res = httpClient.get(url, defaultHeaders(apiKey = null), perCheckTimeoutMs.toInt())) {
                is HttpResult.Failure -> unreachable.add(host)
                is HttpResult.Response -> {
                    if (res.statusCode !in 200..299) {
                        invalidFile.add("$host (HTTP ${res.statusCode})")
                        continue
                    }
                    when (evaluateAssetLinks(res.body, pkg, appCerts)) {
                        AssetLinksMatch.MATCHED -> Unit
                        AssetLinksMatch.INVALID_JSON -> invalidFile.add("$host (invalid JSON)")
                        AssetLinksMatch.PACKAGE_MISSING -> missingPackage.add(host)
                        AssetLinksMatch.CERT_MISMATCH -> certMismatch.add(host)
                    }
                }
            }
        }

        if (invalidFile.isNotEmpty()) {
            return ValidationCheck(
                id = ID_ASSOCIATION_FILE,
                status = CheckStatus.FAIL,
                message = "assetlinks.json missing or invalid on host(s): ${invalidFile.joinToString(", ")}",
                fix = "Configure Android App Links (package name and SHA-256 fingerprint) in the Dashlink dashboard.",
            )
        }
        if (missingPackage.isNotEmpty()) {
            return ValidationCheck(
                id = ID_ASSOCIATION_FILE,
                status = CheckStatus.FAIL,
                message = "Package '$pkg' not found in assetlinks.json on host(s): ${missingPackage.joinToString(", ")}",
                fix = "Add Android package '$pkg' and its SHA-256 signing certificate in the Dashlink dashboard.",
            )
        }
        if (certMismatch.isNotEmpty()) {
            return ValidationCheck(
                id = ID_ASSOCIATION_FILE,
                status = CheckStatus.FAIL,
                message = "Signing certificate SHA-256 mismatch in assetlinks.json on host(s): ${certMismatch.joinToString(", ")}",
                fix = "Update the Android SHA-256 signing certificate fingerprint in the Dashlink dashboard to match this build.",
            )
        }
        if (unreachable.isNotEmpty()) {
            return ValidationCheck(
                id = ID_ASSOCIATION_FILE,
                status = CheckStatus.WARN,
                message = "Could not reach /.well-known/assetlinks.json on host(s): ${unreachable.joinToString(", ")}",
                fix = "Check network connectivity and ensure https://<host>/.well-known/assetlinks.json is publicly accessible.",
            )
        }
        return ValidationCheck(
            id = ID_ASSOCIATION_FILE,
            status = CheckStatus.PASS,
            message = "assetlinks.json matches package '$pkg' and signing certificate on all ${hosts.size} host(s)",
            fix = null,
        )
    }

    private fun checkServer(apiKey: String?, keyPresentValid: Boolean, hosts: List<String>): ServerValidationOutcome {
        if (!keyPresentValid) {
            return ServerValidationOutcome(
                keyCheck = ValidationCheck(
                    id = ID_SERVER_KEY,
                    status = CheckStatus.INFO,
                    message = "not run — fix key.present",
                    fix = "Configure a valid dlk_sdk_ API key first, then re-run validateIntegration().",
                ),
                featuresCheck = ValidationCheck(
                    id = ID_SERVER_FEATURES,
                    status = CheckStatus.INFO,
                    message = "not run — fix key.present",
                    fix = "Configure a valid dlk_sdk_ API key first, then re-run validateIntegration().",
                ),
                serverCreateEnabled = false,
                serverProbabilisticEnabled = false,
            )
        }
        val probeHosts = if (hosts.isNotEmpty()) hosts else listOf(MissReporter.DEFAULT_HOST)
        val hasConfiguredHosts = hosts.isNotEmpty()
        val key = apiKey?.trim().orEmpty()

        var anyCreateEnabled = false
        var anyProbEnabled = false
        var probWindowS: Int? = null
        var sawFeatures = false
        var unsupportedByEdge = false

        val authFailed = mutableListOf<String>()
        val orgMismatch = mutableListOf<String>()
        val inactiveKey = mutableListOf<String>()
        val nonDynamicDomain = mutableListOf<String>()
        val notOk = mutableListOf<String>()
        val unreachable = mutableListOf<String>()

        for (host in probeHosts) {
            val url = "https://$host/_dl/validate"
            when (val res = httpClient.get(url, defaultHeaders(apiKey = key), perCheckTimeoutMs.toInt())) {
                is HttpResult.Failure -> unreachable.add(host)
                is HttpResult.Response -> {
                    if (res.statusCode == 404 && !looksLikeJsonObject(res.body, res.contentType)) {
                        unsupportedByEdge = true
                        continue
                    }
                    if (res.statusCode == 401 || res.statusCode == 403) {
                        authFailed.add("$host (HTTP ${res.statusCode})")
                        continue
                    }
                    if (res.statusCode !in 200..299) {
                        unreachable.add("$host (HTTP ${res.statusCode})")
                        continue
                    }
                    val json = try {
                        JSONObject(res.body)
                    } catch (_: Exception) {
                        unsupportedByEdge = true
                        continue
                    }

                    val createEnabled = json.optBoolean("create_enabled", false)
                    val probObj = json.optJSONObject("probabilistic")
                    val probEnabled = probObj?.optBoolean("enabled", false) ?: false
                    if (probObj != null && probObj.has("window_s")) {
                        probWindowS = probObj.optInt("window_s")
                    }
                    anyCreateEnabled = anyCreateEnabled || createEnabled
                    anyProbEnabled = anyProbEnabled || probEnabled
                    sawFeatures = true

                    if (hasConfiguredHosts) {
                        val ok = json.optBoolean("ok", false)
                        val orgMatched = if (json.has("organization_matched")) {
                            json.optBoolean("organization_matched", false)
                        } else {
                            true
                        }
                        val keyStatus = json.optString("key_status", "")
                        val domainIsDynamic = json.optBoolean("domain_is_dynamic_link", false)

                        if (!orgMatched) {
                            orgMismatch.add(host)
                        } else if (!keyStatus.equals("active", ignoreCase = true)) {
                            inactiveKey.add("$host (status=$keyStatus)")
                        } else if (!domainIsDynamic) {
                            nonDynamicDomain.add(host)
                        } else if (!ok) {
                            notOk.add(host)
                        }
                    }
                }
            }
        }

        val keyCheck = when {
            authFailed.isNotEmpty() -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.FAIL,
                message = "API key rejected by server on ${authFailed.joinToString(", ")}",
                fix = "Verify your dlk_sdk_ API key is active and valid in the Dashlink dashboard.",
            )
            orgMismatch.isNotEmpty() -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.FAIL,
                message = "API key organization does not match host(s): ${orgMismatch.joinToString(", ")}",
                fix = "Use a dlk_sdk_ API key from the same Dashlink organization that owns the configured host.",
            )
            inactiveKey.isNotEmpty() -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.FAIL,
                message = "API key is not active on ${inactiveKey.joinToString(", ")}",
                fix = "Generate or reactivate a dlk_sdk_ API key in the Dashlink dashboard.",
            )
            nonDynamicDomain.isNotEmpty() -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.FAIL,
                message = "Host(s) are not configured as Dynamic Link domains: ${nonDynamicDomain.joinToString(", ")}",
                fix = "Enable Dynamic Links for the domain in the Dashlink dashboard.",
            )
            notOk.isNotEmpty() -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.FAIL,
                message = "Server validation returned ok=false on host(s): ${notOk.joinToString(", ")}",
                fix = "Check your API key and Dynamic Link domain configuration in the Dashlink dashboard.",
            )
            unsupportedByEdge -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.INFO,
                message = "unsupported by edge (/_dl/validate returned 404)",
                fix = "Upgrade the Dashlink edge deployment to enable /_dl/validate.",
            )
            unreachable.isNotEmpty() -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.WARN,
                message = "Could not reach /_dl/validate on ${unreachable.joinToString(", ")}",
                fix = "Check network connectivity to your Dynamic Link host and retry validateIntegration().",
            )
            !hasConfiguredHosts -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.WARN,
                message = "No Dynamic Link hosts configured; host-to-organization match not verified",
                fix = "Call setDynamicLinkHosts(...) to validate your API key against your Dynamic Link domain.",
            )
            else -> ValidationCheck(
                id = ID_SERVER_KEY,
                status = CheckStatus.PASS,
                message = "API key is active and matched to organization for all ${hosts.size} host(s)",
                fix = null,
            )
        }

        val featuresCheck = if (sawFeatures) {
            val windowSuffix = probWindowS?.let { ", window_s=$it" }.orEmpty()
            ValidationCheck(
                id = ID_SERVER_FEATURES,
                status = CheckStatus.INFO,
                message = "create_enabled=$anyCreateEnabled, probabilistic.enabled=$anyProbEnabled$windowSuffix",
                fix = "Configure SDK link creation and probabilistic matching in the Dashlink dashboard.",
            )
        } else {
            ValidationCheck(
                id = ID_SERVER_FEATURES,
                status = CheckStatus.INFO,
                message = "Server feature flags unavailable (/_dl/validate unsupported or unreachable)",
                fix = "Ensure your Dynamic Link host is reachable and running an edge version that supports /_dl/validate.",
            )
        }

        return ServerValidationOutcome(
            keyCheck = keyCheck,
            featuresCheck = featuresCheck,
            serverCreateEnabled = anyCreateEnabled,
            serverProbabilisticEnabled = anyProbEnabled,
        )
    }

    private fun checkNetwork(hosts: List<String>): ValidationCheck {
        val probeHosts = if (hosts.isNotEmpty()) hosts else listOf(MissReporter.DEFAULT_HOST)
        val unreachable = mutableListOf<String>()
        for (host in probeHosts) {
            val url = "https://$host/.well-known/assetlinks.json"
            when (httpClient.headOrGet(url, perCheckTimeoutMs.toInt())) {
                is HttpResult.Response -> Unit
                is HttpResult.Failure -> unreachable.add(host)
            }
        }
        return if (unreachable.isEmpty()) {
            ValidationCheck(
                id = ID_NETWORK,
                status = CheckStatus.PASS,
                message = "All ${probeHosts.size} host(s) reachable over HTTPS",
                fix = null,
            )
        } else {
            ValidationCheck(
                id = ID_NETWORK,
                status = CheckStatus.WARN,
                message = "Host(s) unreachable within timeout: ${unreachable.joinToString(", ")}",
                fix = "Check internet connectivity, DNS, and firewall rules for your Dynamic Link host.",
            )
        }
    }

    private fun defaultHeaders(apiKey: String?): Map<String, String> {
        val headers = linkedMapOf(
            "Accept" to "application/json",
            "User-Agent" to "DashlinkAndroid/${Dashlink.SDK_VERSION}",
        )
        if (!apiKey.isNullOrBlank()) {
            headers["X-API-Key"] = apiKey
        }
        return headers
    }

    internal enum class AssetLinksMatch {
        MATCHED,
        INVALID_JSON,
        PACKAGE_MISSING,
        CERT_MISMATCH,
    }

    internal class AndroidEnvironment(private val context: Context) : Environment {
        private val appContext = context.applicationContext

        override val packageName: String
            get() = appContext.packageName

        override val sdkInt: Int
            get() = Build.VERSION.SDK_INT

        override fun hasHttpsViewIntentFilter(host: String): Boolean {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://$host/"))
                .setPackage(appContext.packageName)
            val pm = appContext.packageManager
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            return resolved.isNotEmpty()
        }

        override fun isDomainVerifiedApi31(host: String): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
            return isDomainVerifiedS(host)
        }

        @TargetApi(Build.VERSION_CODES.S)
        private fun isDomainVerifiedS(host: String): Boolean {
            return try {
                val manager = appContext.getSystemService(DomainVerificationManager::class.java) ?: return false
                val userState = manager.getDomainVerificationUserState(appContext.packageName) ?: return false
                val state = userState.hostToStateMap.entries
                    .firstOrNull { it.key.equals(host, ignoreCase = true) }
                    ?.value
                state == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
            } catch (_: Exception) {
                false
            }
        }

        override fun signingCertSha256Fingerprints(): Set<String> {
            val pm = appContext.packageManager
            val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        appContext.packageName,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(appContext.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                }
                val signingInfo = pkgInfo.signingInfo ?: return emptySet()
                val history = signingInfo.signingCertificateHistory
                val raw = if (signingInfo.hasMultipleSigners() || history.isNullOrEmpty()) {
                    signingInfo.apkContentsSigners
                } else {
                    history
                }
                raw ?: emptyArray()
            } else {
                @Suppress("DEPRECATION")
                val pkgInfo = pm.getPackageInfo(appContext.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                pkgInfo.signatures ?: emptyArray()
            }
            return signatures.mapNotNull { sha256ColonHex(it.toByteArray()) }.toSet()
        }
    }

    internal class UrlConnectionHttpClient : HttpClient {
        override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpResult {
            return execute("GET", url, headers, timeoutMs)
        }

        override fun headOrGet(url: String, timeoutMs: Int): HttpResult {
            val headResult = execute("HEAD", url, emptyMap(), timeoutMs)
            if (headResult is HttpResult.Response && headResult.statusCode == 405) {
                return execute("GET", url, emptyMap(), timeoutMs)
            }
            return headResult
        }

        private fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
        ): HttpResult {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    requestMethod = method
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                val code = conn.responseCode
                val contentType = conn.contentType
                val body = if (method == "HEAD") {
                    ""
                } else {
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    stream?.use { input ->
                        BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
                    }.orEmpty()
                }
                HttpResult.Response(code, contentType, body)
            } catch (e: Exception) {
                HttpResult.Failure(e.message ?: e.javaClass.simpleName, e)
            } finally {
                conn?.disconnect()
            }
        }
    }

    companion object {
        const val PER_CHECK_TIMEOUT_MS = 5_000L
        const val TOTAL_TIMEOUT_MS = 10_000L

        const val ID_KEY_PRESENT = "key.present"
        const val ID_HOSTS_SET = "hosts.set"
        const val ID_MANIFEST_INTENT_FILTER = "manifest.intentFilter"
        const val ID_DOMAIN_VERIFIED = "domain.verified"
        const val ID_ASSOCIATION_FILE = "association.file"
        const val ID_SERVER_KEY = "server.key"
        const val ID_SERVER_FEATURES = "server.features"
        const val ID_NETWORK = "network"

        internal fun normalizeHost(raw: String): String {
            return raw.trim()
                .lowercase(Locale.US)
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore(':')
        }

        internal fun normalizeFingerprint(raw: String): String {
            return raw.trim().uppercase(Locale.US)
        }

        internal fun sha256ColonHex(bytes: ByteArray): String? {
            return try {
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                digest.joinToString(":") { byte -> "%02X".format(Locale.US, byte) }
            } catch (_: Exception) {
                null
            }
        }

        internal fun looksLikeJsonObject(body: String, contentType: String?): Boolean {
            val trimmed = body.trim()
            if (trimmed.isEmpty()) return false
            if (contentType != null && contentType.lowercase(Locale.US).contains("text/html")) {
                return false
            }
            if (!trimmed.startsWith("{")) return false
            return try {
                JSONObject(trimmed)
                true
            } catch (_: Exception) {
                false
            }
        }

        internal fun evaluateAssetLinks(
            body: String,
            packageName: String,
            appCertFingerprints: Set<String>,
        ): AssetLinksMatch {
            val array = try {
                JSONArray(body)
            } catch (_: Exception) {
                return AssetLinksMatch.INVALID_JSON
            }
            var packageFound = false
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: continue
                val target = entry.optJSONObject("target") ?: continue
                val namespace = target.optString("namespace", "")
                if (namespace.isNotEmpty() && namespace != "android_app") continue
                val targetPkg = target.optString("package_name", "")
                if (targetPkg != packageName) continue
                packageFound = true
                val fps = target.optJSONArray("sha256_cert_fingerprints") ?: continue
                for (j in 0 until fps.length()) {
                    val fp = normalizeFingerprint(fps.optString(j, ""))
                    if (fp.isNotEmpty() && fp in appCertFingerprints) {
                        return AssetLinksMatch.MATCHED
                    }
                }
            }
            return if (packageFound) AssetLinksMatch.CERT_MISMATCH else AssetLinksMatch.PACKAGE_MISSING
        }
    }
}
