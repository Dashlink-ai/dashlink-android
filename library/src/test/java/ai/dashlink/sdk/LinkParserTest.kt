package ai.dashlink.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class LinkParserTest {
    @Test
    fun clickIdFromDlCid() {
        val uri = URI("https://jn.dshl.in/GQo0e6?dl_cid=cid-join-1")
        assertEquals("cid-join-1", LinkParser.clickIdFrom(uri))
    }

    @Test
    fun referrerDecodesUrlencodedShortUrl() {
        val encoded = "https%3A%2F%2Fjn.dshl.in%2FGQo0e6%3Fdl_cid%3Dabc123"
        val uri = LinkParser.referrerToUri(encoded)
        assertNotNull(uri)
        assertEquals("jn.dshl.in", uri!!.host)
        assertEquals("/GQo0e6", uri.path)
        assertEquals("abc123", LinkParser.clickIdFrom(uri))
    }

    @Test
    fun referrerExtractsHttpsFromWrappedPlayPayload() {
        val wrapped = "utm_source=google-play&utm_medium=organic&https://jn.dshl.in/nUEWKP?dl_cid=z9"
        val uri = LinkParser.referrerToUri(wrapped)
        assertEquals("jn.dshl.in", uri!!.host)
        assertEquals("z9", LinkParser.clickIdFrom(uri))
    }

    @Test
    fun emptyReferrerIsNull() {
        assertNull(LinkParser.referrerToUri(null))
        assertNull(LinkParser.referrerToUri(""))
    }

    @Test
    fun isDynamicLinkRejectsWellKnown() {
        val uri = URI("https://jn.dshl.in/.well-known/assetlinks.json")
        assertFalse(LinkParser.isDynamicLink(uri, setOf("jn.dshl.in")))
    }

    @Test
    fun isDynamicLinkAcceptsBackHalf() {
        val uri = URI("https://jn.dshl.in/GQo0e6")
        assertTrue(LinkParser.isDynamicLink(uri, setOf("jn.dshl.in")))
        assertFalse(LinkParser.isDynamicLink(uri, setOf("other.dshl.in")))
    }

    @Test
    fun withResolveQueryAddsDeferredContract() {
        val uri = URI("https://jn.dshl.in/GQo0e6?dl_cid=cid-1")
        val out = LinkParser.withResolveQuery(
            uri, "android", true, "referrer", "cid-1", "1.0.0", true,
        )
        val q = out.rawQuery
        assertTrue(q.contains("format=json"))
        assertTrue(q.contains("deferred=1"))
        assertTrue(q.contains("match=referrer"))
        assertTrue(q.contains("click_id=cid-1"))
        assertTrue(q.contains("first_open=1"))
        assertTrue(q.contains("sdk=android"))
        assertTrue(q.contains("sdk_version=1.0.0"))
    }

    @Test
    fun pendingFromJsonMapsContract() {
        val pending = PendingDynamicLink.fromJson(
            mapOf(
                "app_url" to "exampleapp://article/1",
                "destination_url" to "https://example.com/article/1",
                "click_id" to "cid-1",
                "is_deferred" to "1",
                "match_type" to "referrer",
                "outcome" to "deferred_open",
                "utm_source" to "sms",
            ),
            shortUrl = "https://jn.dshl.in/GQo0e6",
        )
        assertEquals("exampleapp://article/1", pending.appUrl)
        assertTrue(pending.isDeferred)
        assertEquals("cid-1", pending.clickId)
        assertEquals("referrer", pending.matchType)
        assertEquals("sms", pending.utmSource)
    }
}
