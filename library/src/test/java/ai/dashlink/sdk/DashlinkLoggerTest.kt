package ai.dashlink.sdk

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URI
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DashlinkLoggerTest {
    private val platformLines = mutableListOf<Triple<LogLevel, String, String>>()

    @Before
    fun setUp() {
        DashlinkLogger.reset()
        DashlinkLogger.platformLogger = { lvl, tag, msg ->
            platformLines.add(Triple(lvl, tag, msg))
        }
    }

    @After
    fun tearDown() {
        DashlinkLogger.reset()
    }

    @Test
    fun loggingOffByDefaultEmitsZeroLinesAndDoesNotInvokeHandler() {
        val handlerLines = Collections.synchronizedList(mutableListOf<Pair<LogLevel, String>>())
        Dashlink.setLogHandler { lvl, msg -> handlerLines.add(lvl to msg) }

        DashlinkLogger.error("err")
        DashlinkLogger.info("info")
        DashlinkLogger.debug("dbg")

        assertTrue(platformLines.isEmpty())
        assertTrue(handlerLines.isEmpty())
    }

    @Test
    fun loggingLevelsFilterMessagesAndUseDashlinkTag() {
        val handlerLines = Collections.synchronizedList(mutableListOf<Pair<LogLevel, String>>())
        Dashlink.setLogHandler { lvl, msg -> handlerLines.add(lvl to msg) }

        Dashlink.enableLogging(LogLevel.ERROR)
        DashlinkLogger.error("e1")
        DashlinkLogger.info("i1")
        DashlinkLogger.debug("d1")
        assertTrue(DashlinkLogger.flushHandlerForTests())
        assertEquals(listOf(LogLevel.ERROR to "e1"), handlerLines)

        handlerLines.clear()
        platformLines.clear()
        Dashlink.enableLogging(LogLevel.INFO)
        DashlinkLogger.error("e2")
        DashlinkLogger.info("i2")
        DashlinkLogger.debug("d2")
        assertTrue(DashlinkLogger.flushHandlerForTests())
        assertEquals(listOf(LogLevel.ERROR to "e2", LogLevel.INFO to "i2"), handlerLines)
        assertTrue(platformLines.all { it.second == "Dashlink" })

        handlerLines.clear()
        Dashlink.enableLogging() // default = DEBUG
        DashlinkLogger.error("e3")
        DashlinkLogger.info("i3")
        DashlinkLogger.debug("d3")
        assertTrue(DashlinkLogger.flushHandlerForTests())
        assertEquals(
            listOf(LogLevel.ERROR to "e3", LogLevel.INFO to "i3", LogLevel.DEBUG to "d3"),
            handlerLines,
        )
    }

    @Test
    fun maskApiKeyNeverExposesFullKeyAndRedactsMalformedValues() {
        val secret = "dlk_sdk_9f8e7d6c5b4a3210"
        val masked = DashlinkLogger.maskApiKey(secret)
        assertEquals("dlk_sdk_9f8e***", masked)
        assertFalse(masked.contains(secret))

        assertEquals("<redacted>", DashlinkLogger.maskApiKey("dlk_live_9f8e7d6c5b4a"))
        assertEquals("<redacted>", DashlinkLogger.maskApiKey("dlk_sdk_1234"))
        assertEquals("<redacted>", DashlinkLogger.maskApiKey("dlk_sdk_"))
        assertEquals("<redacted>", DashlinkLogger.maskApiKey(""))
        assertEquals("<redacted>", DashlinkLogger.maskApiKey(null))
    }

    @Test
    fun sanitizeUrlStripsQueryAndUserData() {
        val uri = URI("https://brand.dshl.in/Ab12Cd?email=alice@example.com&token=secret")
        assertEquals("https://brand.dshl.in/Ab12Cd", DashlinkLogger.sanitizeUrl(uri))
    }

    @Test
    fun handlerExceptionIsSwallowedAndDoesNotCrashSdk() {
        Dashlink.enableLogging(LogLevel.DEBUG)
        Dashlink.setLogHandler { _, _ -> throw RuntimeException("boom from app logger") }

        DashlinkLogger.info("still works")
        assertTrue(DashlinkLogger.flushHandlerForTests())
        assertEquals(1, platformLines.size)
        assertEquals("still works", platformLines.single().third)
    }

    @Test
    fun deferredRecoveryEmitsOrderedLogLinesWhenEnabled() {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        Dashlink.enableLogging(LogLevel.DEBUG)
        Dashlink.setLogHandler { _, msg -> lines.add(msg) }

        var consumed = false
        val recovery = DeferredRecovery(
            store = object : DeferredRecovery.FlagStore {
                override fun isConsumed() = consumed
                override fun markConsumed() { consumed = true }
            },
            readReferrer = { "dl=https%3A%2F%2Fbrand.dshl.in%2FAb12Cd" },
            resolveRemote = { uri, _, _, _ ->
                PendingDynamicLink(
                    shortUrl = uri.toString(),
                    destinationUrl = "https://example.com/item",
                    appUrl = "myapp://item",
                    fallbackUrl = null,
                    clickId = "clk_123",
                    utmSource = null,
                    utmMedium = null,
                    utmCampaign = null,
                    isDeferred = true,
                    matchType = "referrer",
                    outcome = "open_app",
                )
            },
            reportMiss = {},
        )

        recovery.resolve(null, setOf("brand.dshl.in"))
        assertTrue(DashlinkLogger.flushHandlerForTests())
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains("deferred path: referrer"))
        assertTrue(lines[1].contains("consume decision: marked consumed"))

        lines.clear()
        recovery.resolve(null, setOf("brand.dshl.in"))
        assertTrue(DashlinkLogger.flushHandlerForTests())
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("already consumed"))
    }

    @Test
    fun blockingLogHandlerDoesNotStallResolve() {
        val handlerEntered = CountDownLatch(1)
        val releaseHandler = CountDownLatch(1)
        Dashlink.enableLogging(LogLevel.DEBUG)
        Dashlink.setLogHandler { _, _ ->
            handlerEntered.countDown()
            releaseHandler.await(30, TimeUnit.SECONDS)
        }

        var consumed = false
        val recovery = DeferredRecovery(
            store = object : DeferredRecovery.FlagStore {
                override fun isConsumed() = consumed
                override fun markConsumed() { consumed = true }
            },
            readReferrer = { "dl=https%3A%2F%2Fbrand.dshl.in%2FAb12Cd" },
            resolveRemote = { uri, _, _, _ ->
                PendingDynamicLink(
                    shortUrl = uri.toString(),
                    destinationUrl = "https://example.com/item",
                    appUrl = "myapp://item",
                    fallbackUrl = null,
                    clickId = "clk_block",
                    utmSource = null,
                    utmMedium = null,
                    utmCampaign = null,
                    isDeferred = true,
                    matchType = "referrer",
                    outcome = "open_app",
                )
            },
            reportMiss = {},
        )

        try {
            val startMs = System.currentTimeMillis()
            val resolved = recovery.resolve(null, setOf("brand.dshl.in"))
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue("Expected non-null resolved link", resolved != null)
            assertTrue("Blocking logHandler must not stall resolve (elapsed=${elapsedMs}ms)", elapsedMs < 500L)
            assertTrue("Handler should have been invoked on background thread", handlerEntered.await(2, TimeUnit.SECONDS))
        } finally {
            releaseHandler.countDown()
        }
    }
}
