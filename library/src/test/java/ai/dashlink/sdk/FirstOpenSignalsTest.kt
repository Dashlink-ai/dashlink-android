package ai.dashlink.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FirstOpenSignalsTest {
    @Test
    fun normalizeLanguageTagExtractsLowercasedPrimarySubtagAndMapsLegacyCodes() {
        assertEquals("en", FirstOpenSignals.normalizeLanguageTag("en-IN"))
        assertEquals("hi", FirstOpenSignals.normalizeLanguageTag("hi_IN"))
        assertEquals("zh", FirstOpenSignals.normalizeLanguageTag("zh-Hans-CN"))
        assertEquals("en", FirstOpenSignals.normalizeLanguageTag("EN-US,en;q=0.9"))
        assertEquals("he", FirstOpenSignals.normalizeLanguageTag("iw"))
        assertEquals("he", FirstOpenSignals.normalizeLanguageTag("iw-IL"))
        assertEquals("id", FirstOpenSignals.normalizeLanguageTag("in"))
        assertEquals("id", FirstOpenSignals.normalizeLanguageTag("in_ID"))
        assertEquals("yi", FirstOpenSignals.normalizeLanguageTag("ji"))
        assertNull(FirstOpenSignals.normalizeLanguageTag("*"))
        assertNull(FirstOpenSignals.normalizeLanguageTag(""))
        assertNull(FirstOpenSignals.normalizeLanguageTag("   "))
        assertNull(FirstOpenSignals.normalizeLanguageTag(null))
    }

    @Test
    fun sendsAcceptLanguageAndWholeMillisecondsInstallAgeOnFirstOpenWithClickId() {
        val headers = FirstOpenSignals.buildHeaders(
            firstOpen = true,
            clickId = "cid-123",
            probabilisticMatchingEnabled = true,
            autoTimeEnabled = true,
            languageTag = "en-IN",
            elapsedSinceInstallMs = 45_999L,
        )
        assertEquals(
            mapOf(
                FirstOpenSignals.HEADER_ACCEPT_LANGUAGE to "en",
                FirstOpenSignals.HEADER_INSTALL_AGE to "45999",
            ),
            headers,
        )
    }

    @Test
    fun omitsBothHeadersWhenProbabilisticMatchingIsDisabled() {
        val headers = FirstOpenSignals.buildHeaders(
            firstOpen = true,
            clickId = "cid-123",
            probabilisticMatchingEnabled = false,
            autoTimeEnabled = true,
            languageTag = "en-IN",
            elapsedSinceInstallMs = 12_000L,
        )
        assertTrue(headers.isEmpty())
    }

    @Test
    fun omitsBothHeadersOnNonFirstOpenLiveTap() {
        val headers = FirstOpenSignals.buildHeaders(
            firstOpen = false,
            clickId = "cid-123",
            probabilisticMatchingEnabled = true,
            autoTimeEnabled = true,
            languageTag = "en-IN",
            elapsedSinceInstallMs = 12_000L,
        )
        assertTrue(headers.isEmpty())
    }

    @Test
    fun omitsBothHeadersWhenClickIdMissing() {
        val headers = FirstOpenSignals.buildHeaders(
            firstOpen = true,
            clickId = null,
            probabilisticMatchingEnabled = true,
            autoTimeEnabled = true,
            languageTag = "en-IN",
            elapsedSinceInstallMs = 12_000L,
        )
        assertTrue(headers.isEmpty())
    }

    @Test
    fun failsClosedWhenAutoTimeOffOrElapsedNegativeOrNull() {
        assertTrue(
            FirstOpenSignals.buildHeaders(
                firstOpen = true,
                clickId = "cid-1",
                probabilisticMatchingEnabled = true,
                autoTimeEnabled = false,
                languageTag = "en",
                elapsedSinceInstallMs = 5_000L,
            ).isEmpty(),
        )
        assertTrue(
            FirstOpenSignals.buildHeaders(
                firstOpen = true,
                clickId = "cid-1",
                probabilisticMatchingEnabled = true,
                autoTimeEnabled = true,
                languageTag = "en",
                elapsedSinceInstallMs = -1L,
            ).isEmpty(),
        )
        assertTrue(
            FirstOpenSignals.buildHeaders(
                firstOpen = true,
                clickId = "cid-1",
                probabilisticMatchingEnabled = true,
                autoTimeEnabled = true,
                languageTag = "en",
                elapsedSinceInstallMs = null,
            ).isEmpty(),
        )
    }

    @Test
    fun omitsAcceptLanguageWhenMissingButStillSendsInstallAge() {
        val headers = FirstOpenSignals.buildHeaders(
            firstOpen = true,
            clickId = "cid-1",
            probabilisticMatchingEnabled = true,
            autoTimeEnabled = true,
            languageTag = "*",
            elapsedSinceInstallMs = 0L,
        )
        assertEquals(mapOf(FirstOpenSignals.HEADER_INSTALL_AGE to "0"), headers)
    }

    @Test
    fun resolveClientSendsExtraHeadersAndParsesStructuredParamsOverHttp() {
        val capturedHeaders = CopyOnWriteArrayList<Map<String, String>>()
        val payload = """{"app_url":"myapp://ok","is_deferred":"1","deep_link_value":"promo","params":{"badge":"🎉"}}"""
            .toByteArray(StandardCharsets.UTF_8)
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val ready = CountDownLatch(1)
        val worker = Thread {
            ready.countDown()
            repeat(2) {
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    val headers = linkedMapOf<String, String>()
                    reader.readLine() // request line
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                    }
                    capturedHeaders.add(headers)
                    val out = socket.getOutputStream()
                    val head = "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                    out.write(head.toByteArray(StandardCharsets.US_ASCII))
                    out.write(payload)
                    out.flush()
                }
            }
        }
        worker.isDaemon = true
        worker.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))

        try {
            val uri = URI("http://127.0.0.1:${server.localPort}/Ab12Cd?format=json&first_open=1")
            val json = ResolveClient.fetch(
                uri = uri,
                apiKey = "dlk_sdk_test",
                extraHeaders = mapOf(
                    FirstOpenSignals.HEADER_ACCEPT_LANGUAGE to "hi",
                    FirstOpenSignals.HEADER_INSTALL_AGE to "30",
                ),
            )
            val pending = PendingDynamicLink.fromJsonObject(json, shortUrl = uri.toString(), isFirstOpen = true)

            assertEquals("myapp://ok", pending.appUrl)
            assertEquals("promo", pending.deepLinkValue)
            assertEquals(mapOf("badge" to "🎉"), pending.params)
            assertTrue(pending.isFirstOpen)
            assertTrue(pending.isDeferred)

            // Second request without extraHeaders (e.g., live tap or opt-out).
            ResolveClient.fetch(uri = uri, apiKey = "dlk_sdk_test")
            worker.join(5_000)

            assertEquals(2, capturedHeaders.size)
            assertEquals("hi", capturedHeaders[0]["accept-language"])
            assertEquals("30", capturedHeaders[0]["x-dl-install-age"])
            assertNull(capturedHeaders[1]["x-dl-install-age"])
            assertFalse(capturedHeaders[1]["accept-language"] == "hi")
        } finally {
            server.close()
        }
    }
}
