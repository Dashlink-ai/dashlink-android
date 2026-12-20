package ai.dashlink.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingDynamicLinkTest {
    @Test
    fun parsesFullStructuredPayloadWithAllSixUtmsAndG1Params() {
        val body = """
            {
              "app_url": "myapp://promo/42",
              "destination_url": "https://example.com/promo/42",
              "fallback_url": "https://example.com/fallback",
              "click_id": "cid-full-1",
              "is_deferred": "1",
              "match_type": "referrer",
              "outcome": "deferred_open",
              "utm_source": "newsletter",
              "utm_medium": "email",
              "utm_campaign": "launch",
              "utm_term": "deep-linking",
              "utm_content": "hero-cta",
              "utm_id": "cmp-2026",
              "deep_link_value": "promo_42",
              "params": {
                "sku": "PRO-ANNUAL",
                "coupon": "SAVE20",
                "ref": "friend_99"
              },
              "match_confidence": 0.92
            }
        """.trimIndent()

        val json = ResolveClient.parseJson(body)
        val pending = PendingDynamicLink.fromJsonObject(
            json = json,
            shortUrl = "https://demo.dshl.in/Ab12Cd",
            isFirstOpen = true,
        )

        assertEquals("myapp://promo/42", pending.appUrl)
        assertEquals("https://example.com/promo/42", pending.destinationUrl)
        assertEquals("https://example.com/fallback", pending.fallbackUrl)
        assertEquals("cid-full-1", pending.clickId)
        assertTrue(pending.isDeferred)
        assertTrue(pending.isFirstOpen)
        assertEquals("referrer", pending.matchType)
        assertEquals("deferred_open", pending.outcome)
        assertEquals("newsletter", pending.utmSource)
        assertEquals("email", pending.utmMedium)
        assertEquals("launch", pending.utmCampaign)
        assertEquals("deep-linking", pending.utmTerm)
        assertEquals("hero-cta", pending.utmContent)
        assertEquals("cmp-2026", pending.utmId)
        assertEquals("https://demo.dshl.in/Ab12Cd", pending.shortUrl)
        assertEquals("promo_42", pending.deepLinkValue)
        assertEquals(
            mapOf("sku" to "PRO-ANNUAL", "coupon" to "SAVE20", "ref" to "friend_99"),
            pending.params,
        )
        assertNotNull(pending.matchConfidence)
        assertEquals(0.92f, pending.matchConfidence!!, 0.0001f)
    }

    @Test
    fun missingOrEmptyOptionalFieldsDefaultToNullAndEmptyParamsMap() {
        val body = """
            {
              "app_url": "myapp://home",
              "destination_url": "https://example.com/home",
              "is_deferred": "0",
              "utm_source": "",
              "utm_term": null,
              "deep_link_value": null,
              "params": {},
              "match_confidence": null
            }
        """.trimIndent()

        val pending = PendingDynamicLink.fromJsonObject(
            json = ResolveClient.parseJson(body),
            shortUrl = "https://demo.dshl.in/Home",
            isFirstOpen = false,
        )

        assertEquals("myapp://home", pending.appUrl)
        assertFalse(pending.isDeferred)
        assertFalse(pending.isFirstOpen)
        assertNull(pending.utmSource)
        assertNull(pending.utmTerm)
        assertNull(pending.utmContent)
        assertNull(pending.utmId)
        assertNull(pending.deepLinkValue)
        assertEquals(emptyMap<String, String>(), pending.params)
        assertNull(pending.matchConfidence)
    }

    @Test
    fun oldEdgePayloadWithoutG1OrG2FieldsDefaultsCleanly() {
        val body = """
            {
              "app_url": "myapp://legacy",
              "destination_url": "https://example.com/legacy",
              "is_deferred": "0"
            }
        """.trimIndent()

        val pending = PendingDynamicLink.fromJsonObject(ResolveClient.parseJson(body))
        assertEquals("myapp://legacy", pending.appUrl)
        assertNull(pending.utmTerm)
        assertNull(pending.utmContent)
        assertNull(pending.utmId)
        assertFalse(pending.isFirstOpen)
        assertNull(pending.deepLinkValue)
        assertTrue(pending.params.isEmpty())
        assertNull(pending.matchConfidence)
    }

    @Test
    fun unicodeAndEmojiRoundTripThroughJsonAndStorage() {
        val body = """
            {
              "app_url": "myapp://gift",
              "deep_link_value": "diwali_🪔_2026",
              "params": {
                "greeting": "नमस्ते 🙏",
                "emoji_zwj": "👨‍👩‍👧‍👦🚀",
                "jp": "日本語テスト",
                "accent": "café crème"
              }
            }
        """.trimIndent()

        val parsed = PendingDynamicLink.fromJsonObject(
            json = ResolveClient.parseJson(body),
            shortUrl = "https://demo.dshl.in/Gift",
            isFirstOpen = true,
        )
        assertEquals("diwali_🪔_2026", parsed.deepLinkValue)
        assertEquals("नमस्ते 🙏", parsed.params["greeting"])
        assertEquals("👨‍👩‍👧‍👦🚀", parsed.params["emoji_zwj"])
        assertEquals("日本語テスト", parsed.params["jp"])
        assertEquals("café crème", parsed.params["accent"])

        val restored = PendingDynamicLink.fromStoredJson(parsed.toJsonObject().toString())
        assertEquals(parsed, restored)
    }

    @Test
    fun backwardsCompatibleConstructorAndMapFromJsonStillWork() {
        val minimal = PendingDynamicLink(appUrl = "myapp://item/1")
        assertEquals("myapp://item/1", minimal.appUrl)
        assertFalse(minimal.isFirstOpen)
        assertTrue(minimal.params.isEmpty())
        assertNull(minimal.deepLinkValue)
        assertNull(minimal.matchConfidence)

        val fromMap = PendingDynamicLink.fromJson(
            mapOf(
                "app_url" to "myapp://item/2",
                "utm_term" to "term1",
                "utm_content" to "content1",
                "utm_id" to "id1",
                "deep_link_value" to "val1",
            ),
            shortUrl = "https://demo.dshl.in/Item2",
        )
        assertEquals("myapp://item/2", fromMap.appUrl)
        assertEquals("term1", fromMap.utmTerm)
        assertEquals("content1", fromMap.utmContent)
        assertEquals("id1", fromMap.utmId)
        assertEquals("val1", fromMap.deepLinkValue)
        assertTrue(fromMap.params.isEmpty())
    }

    @Test
    fun legacy11ArgConstructorExistsForJavaBinaryCompatibility() {
        val ctor = PendingDynamicLink::class.java.getDeclaredConstructor(
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Boolean::class.javaPrimitiveType,
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
        )
        assertTrue(java.lang.reflect.Modifier.isPublic(ctor.modifiers))
        // DeprecationLevel.HIDDEN marks the bridge ACC_SYNTHETIC; precompiled 1.0.x Java
        // bytecode still links to it (verified by running a javac-compiled 1.0.x caller).
        val pending = ctor.newInstance(
            "myapp://legacy",
            "https://example.com/legacy",
            "https://example.com/fallback",
            "cid-legacy",
            true,
            "referrer",
            "deferred_open",
            "sms",
            "paid",
            "launch",
            "https://demo.dshl.in/Legacy",
        )
        assertEquals("myapp://legacy", pending.appUrl)
        assertEquals("https://example.com/legacy", pending.destinationUrl)
        assertEquals("https://example.com/fallback", pending.fallbackUrl)
        assertEquals("cid-legacy", pending.clickId)
        assertTrue(pending.isDeferred)
        assertEquals("referrer", pending.matchType)
        assertEquals("deferred_open", pending.outcome)
        assertEquals("sms", pending.utmSource)
        assertEquals("paid", pending.utmMedium)
        assertEquals("launch", pending.utmCampaign)
        assertEquals("https://demo.dshl.in/Legacy", pending.shortUrl)
        assertNull(pending.utmTerm)
        assertFalse(pending.isFirstOpen)
        assertNull(pending.deepLinkValue)
        assertTrue(pending.params.isEmpty())
        assertNull(pending.matchConfidence)
    }
}
