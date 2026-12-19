package ai.dashlink.sdk

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import android.provider.Settings
import java.util.Locale

/**
 * First-open deterministic resolve signal headers (scope §1A & §7.3).
 *
 * Added ONLY on the first-open deterministic resolve that carries a `dl_cid`,
 * and ONLY when [Dashlink.isProbabilisticMatchingEnabled] is true and Android's
 * automatic time setting (`Settings.Global.AUTO_TIME == 1`) is enabled.
 */
internal object FirstOpenSignals {
    const val HEADER_ACCEPT_LANGUAGE = "Accept-Language"
    const val HEADER_INSTALL_AGE = "X-DL-Install-Age"

    /**
     * Normalize a locale / language tag to its lower-cased primary subtag only,
     * mapping Android legacy ISO-639 codes (`iw`->`he`, `in`->`id`, `ji`->`yi`).
     * Returns null for blank values or `*`.
     */
    fun normalizeLanguageTag(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (trimmed == "*") return null
        val primary = trimmed
            .substringBefore(',')
            .substringBefore(';')
            .substringBefore('-')
            .substringBefore('_')
            .trim()
            .lowercase(Locale.ROOT)
        if (primary.isEmpty() || primary == "*") return null
        return when (primary) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> primary
        }
    }

    /**
     * Build the optional first-open resolve headers.
     *
     * Fails closed to an empty map whenever:
     * - this is not a first-open resolve (`firstOpen == false`),
     * - there is no `dl_cid` / click ID on the link,
     * - probabilistic matching signals are disabled by the host app,
     * - Android automatic time is off, or
     * - `elapsedSinceInstallMs` is unavailable or negative.
     */
    fun buildHeaders(
        firstOpen: Boolean,
        clickId: String?,
        probabilisticMatchingEnabled: Boolean,
        autoTimeEnabled: Boolean,
        languageTag: String?,
        elapsedSinceInstallMs: Long?,
    ): Map<String, String> {
        if (!firstOpen) return emptyMap()
        if (clickId.isNullOrBlank()) return emptyMap()
        if (!probabilisticMatchingEnabled) return emptyMap()
        if (!autoTimeEnabled) return emptyMap()
        if (elapsedSinceInstallMs == null || elapsedSinceInstallMs < 0L) return emptyMap()

        val headers = linkedMapOf<String, String>()
        normalizeLanguageTag(languageTag)?.let { headers[HEADER_ACCEPT_LANGUAGE] = it }
        headers[HEADER_INSTALL_AGE] = (elapsedSinceInstallMs / 1000L).toString()
        return headers
    }

    fun buildHeadersForAndroid(
        context: Context,
        firstOpen: Boolean,
        clickId: String?,
        probabilisticMatchingEnabled: Boolean,
    ): Map<String, String> {
        if (!firstOpen || clickId.isNullOrBlank() || !probabilisticMatchingEnabled) {
            return emptyMap()
        }
        return buildHeaders(
            firstOpen = firstOpen,
            clickId = clickId,
            probabilisticMatchingEnabled = probabilisticMatchingEnabled,
            autoTimeEnabled = isAutoTimeEnabled(context),
            languageTag = readSystemLanguageTag(),
            elapsedSinceInstallMs = readElapsedSinceInstallMs(context),
        )
    }

    /**
     * Read the system locale list's first tag (NOT `Locale.getDefault()`, which
     * Android 13+ per-app language can diverge from the browser's system locale).
     */
    internal fun readSystemLanguageTag(): String? {
        return try {
            val config = Resources.getSystem().configuration
            val locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val locales = config.locales
                if (!locales.isEmpty) locales[0] else null
            } else {
                @Suppress("DEPRECATION")
                config.locale
            }
            locale?.language
        } catch (_: Exception) {
            null
        }
    }

    internal fun isAutoTimeEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    internal fun readElapsedSinceInstallMs(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Long? {
        return try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            val firstInstallTime = info.firstInstallTime
            if (firstInstallTime <= 0L) null else nowMs - firstInstallTime
        } catch (_: Exception) {
            null
        }
    }
}
