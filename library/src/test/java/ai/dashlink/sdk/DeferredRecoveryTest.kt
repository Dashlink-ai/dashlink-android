package ai.dashlink.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class DeferredRecoveryTest {
    private class MemoryStore : DeferredRecovery.FlagStore {
        var consumed = false
        override fun isConsumed(): Boolean = consumed
        override fun markConsumed() {
            consumed = true
        }
    }

    private class Harness(var referrer: String? = null) {
        val store = MemoryStore()
        val misses = mutableListOf<String>()
        val resolves = mutableListOf<Pair<URI, String>>()
        var referrerReads = 0
        val recovery = DeferredRecovery(
            store = store,
            readReferrer = {
                referrerReads++
                referrer
            },
            resolveRemote = { uri, _, match, _ ->
                resolves += uri to match
                PendingDynamicLink(appUrl = "https://example.com/item/1", shortUrl = uri.toString())
            },
            reportMiss = { reason -> misses += reason },
        )
    }

    private val hosts = setOf("demo.dshl.in")

    @Test
    fun missSentOnceOnFirstLaunchWithNoReferrer() {
        val h = Harness(referrer = null)
        assertNull(h.recovery.resolve(null, hosts))
        assertEquals(listOf("no_referrer"), h.misses)
        assertTrue(h.store.consumed)
        assertTrue(h.resolves.isEmpty())
    }

    @Test
    fun missSentForOrganicPlayReferrer() {
        val h = Harness(referrer = "utm_source=google-play&utm_medium=organic")
        assertNull(h.recovery.resolve(null, hosts))
        assertEquals(listOf("no_referrer"), h.misses)
    }

    @Test
    fun missSentForForeignUrlInReferrer() {
        val h = Harness(referrer = "https%3A%2F%2Fother.example.com%2Fpromo")
        assertNull(h.recovery.resolve(null, hosts))
        assertEquals(listOf("no_referrer"), h.misses)
    }

    @Test
    fun missNotSentOnSecondLaunch() {
        val h = Harness(referrer = null)
        assertNull(h.recovery.resolve(null, hosts))
        assertNull(h.recovery.resolve(null, hosts))
        assertNull(h.recovery.resolve(null, hosts))
        assertEquals(1, h.misses.size)
        assertEquals(1, h.referrerReads)
    }

    @Test
    fun missNotSentWhenOpenedByDashlinkLink() {
        val h = Harness(referrer = null)
        val pending = h.recovery.resolve("https://demo.dshl.in/Ab12Cd", hosts)
        assertNotNull(pending)
        assertEquals("direct", h.resolves.single().second)
        assertTrue(h.misses.isEmpty())
        assertFalse(h.store.consumed)
    }

    @Test
    fun missNotSentWhenOpenedByOtherLink() {
        val h = Harness(referrer = null)
        assertNull(h.recovery.resolve("myapp://product/42", hosts))
        assertTrue(h.misses.isEmpty())
        assertTrue(h.store.consumed)
        assertNull(h.recovery.resolve(null, hosts))
        assertTrue(h.misses.isEmpty())
    }

    @Test
    fun missNotSentOnSuccessfulRecovery() {
        val h = Harness(referrer = "https%3A%2F%2Fdemo.dshl.in%2FAb12Cd%3Fdl_cid%3Dcid-1")
        val pending = h.recovery.resolve(null, hosts)
        assertNotNull(pending)
        assertEquals("referrer", h.resolves.single().second)
        assertEquals("cid-1", LinkParser.clickIdFrom(h.resolves.single().first))
        assertTrue(h.misses.isEmpty())
        assertTrue(h.store.consumed)
        assertNull(h.recovery.resolve(null, hosts))
        assertTrue(h.misses.isEmpty())
    }

    @Test
    fun shortUrlWithoutDlCidKeepsTodaysBehaviour() {
        val h = Harness(referrer = "https%3A%2F%2Fdemo.dshl.in%2FAb12Cd")
        val pending = h.recovery.resolve(null, hosts)
        assertNotNull(pending)
        assertEquals("referrer", h.resolves.single().second)
        assertTrue(h.misses.isEmpty())
    }

    @Test
    fun missUriUsesFirstConfiguredHost() {
        val uri = MissReporter.missUri(linkedSetOf("brand.dshl.in", "second.dshl.in"), "no_referrer", "1.0.3")
        assertEquals("https://brand.dshl.in/_dl/deferred-miss?platform=android&reason=no_referrer&sdk=android&sdk_version=1.0.3", uri.toString())
    }

    @Test
    fun missUriFallsBackToDshlIn() {
        val uri = MissReporter.missUri(emptySet(), "no_referrer", "1.0.3")
        assertEquals("dshl.in", uri.host)
        assertEquals("/_dl/deferred-miss", uri.path)
        assertFalse(uri.rawQuery.contains("click_id"))
        assertFalse(uri.rawQuery.contains("dl_cid"))
    }

    @Test
    fun missHostNormalisesSchemeAndPath() {
        assertEquals("brand.dshl.in", MissReporter.missHost(listOf(" HTTPS://Brand.dshl.in/ ")))
    }
}
