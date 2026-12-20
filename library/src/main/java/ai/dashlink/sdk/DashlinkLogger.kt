package ai.dashlink.sdk

import android.util.Log
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Verbosity level for Dashlink SDK diagnostic logging.
 *
 * Logging is [NONE] (off) by default. Call [Dashlink.enableLogging] to turn it on.
 */
enum class LogLevel {
    NONE,
    ERROR,
    INFO,
    DEBUG,
}

internal object DashlinkLogger {
    const val TAG = "Dashlink"
    private const val KEY_PREFIX = "dlk_sdk_"

    @Volatile
    var level: LogLevel = LogLevel.NONE

    @Volatile
    var handler: ((LogLevel, String) -> Unit)? = null

    @Volatile
    internal var platformLogger: (LogLevel, String, String) -> Unit = ::logToAndroid

    @Volatile
    private var handlerExecutor: ExecutorService = newHandlerExecutor()

    private fun newHandlerExecutor(): ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "dashlink-log-handler").apply { isDaemon = true }
    }

    /**
     * Mask a Dashlink SDK API key so the full secret is never written to logs.
     *
     * Valid `dlk_sdk_` keys with more than 4 characters after the prefix are
     * masked to `dlk_sdk_<first4>***`; malformed or short values become `<redacted>`.
     */
    fun maskApiKey(apiKey: String?): String {
        val trimmed = apiKey?.trim().orEmpty()
        if (!trimmed.startsWith(KEY_PREFIX)) {
            return "<redacted>"
        }
        val suffix = trimmed.removePrefix(KEY_PREFIX)
        if (suffix.length <= 4) {
            return "<redacted>"
        }
        return "$KEY_PREFIX${suffix.substring(0, 4)}***"
    }

    /**
     * Return only `scheme://host/path` so query parameters or user data are never logged.
     */
    fun sanitizeUrl(uri: URI?): String {
        if (uri == null) return "<none>"
        val scheme = uri.scheme ?: "https"
        val host = uri.host ?: "<unknown>"
        val path = uri.path.orEmpty()
        return "$scheme://$host$path"
    }

    fun error(message: String) = log(LogLevel.ERROR, message)

    fun info(message: String) = log(LogLevel.INFO, message)

    fun debug(message: String) = log(LogLevel.DEBUG, message)

    fun log(eventLevel: LogLevel, message: String) {
        if (eventLevel == LogLevel.NONE) return
        val currentLevel = level
        if (currentLevel == LogLevel.NONE || eventLevel.ordinal > currentLevel.ordinal) {
            return
        }
        try {
            platformLogger(eventLevel, TAG, message)
        } catch (_: Throwable) {
            // Never let platform logging crash the SDK.
        }
        val currentHandler = handler
        if (currentHandler != null) {
            try {
                handlerExecutor.execute {
                    try {
                        currentHandler(eventLevel, message)
                    } catch (_: Throwable) {
                        // Swallow user logHandler exceptions so they never crash the SDK (AC-G3-7).
                    }
                }
            } catch (_: Throwable) {
                // Never let executor rejection crash the SDK.
            }
        }
    }

    internal fun flushHandlerForTests(timeoutMs: Long = 2_000L): Boolean {
        val latch = CountDownLatch(1)
        return try {
            handlerExecutor.execute { latch.countDown() }
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            false
        }
    }

    internal fun reset() {
        level = LogLevel.NONE
        handler = null
        platformLogger = ::logToAndroid
        val previous = handlerExecutor
        handlerExecutor = newHandlerExecutor()
        previous.shutdownNow()
    }

    private fun logToAndroid(eventLevel: LogLevel, tag: String, message: String) {
        when (eventLevel) {
            LogLevel.ERROR -> Log.e(tag, message)
            LogLevel.INFO -> Log.i(tag, message)
            LogLevel.DEBUG -> Log.d(tag, message)
            LogLevel.NONE -> Unit
        }
    }
}
