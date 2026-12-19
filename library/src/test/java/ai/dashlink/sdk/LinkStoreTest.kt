package ai.dashlink.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkStoreTest {
    private class MemoryStorage : LinkStore.KeyValueStorage {
        val map = linkedMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    private fun link(id: String, firstOpen: Boolean = false) = PendingDynamicLink(
        appUrl = "myapp://item/$id",
        destinationUrl = "https://example.com/item/$id",
        clickId = "cid-$id",
        isDeferred = firstOpen,
        isFirstOpen = firstOpen,
        utmSource = "src-$id",
        utmTerm = "term-$id",
        utmContent = "content-$id",
        utmId = "id-$id",
        shortUrl = "https://demo.dshl.in/$id",
        deepLinkValue = "val-$id",
        params = mapOf("k" to "v-$id", "emoji" to "🚀"),
        matchConfidence = if (firstOpen) 0.88f else null,
    )

    @Test
    fun emptyStoreReturnsNullForFirstAndLatest() {
        val store = LinkStore(MemoryStorage())
        assertNull(store.getFirstLink())
        assertNull(store.getLatestLink())
    }

    @Test
    fun firstResolveSetsBothAndSecondUpdatesOnlyLatest() {
        val storage = MemoryStorage()
        val store = LinkStore(storage)
        val first = link("1", firstOpen = true)
        val second = link("2", firstOpen = false)

        store.record(first)
        assertEquals(first, store.getFirstLink())
        assertEquals(first, store.getLatestLink())

        store.record(second)
        assertEquals(first, store.getFirstLink())
        assertEquals(second, store.getLatestLink())
    }

    @Test
    fun clearStoredLinksResetsBothAndNextResolveRepopulatesFirst() {
        val storage = MemoryStorage()
        val store = LinkStore(storage)
        val first = link("1", firstOpen = true)
        val afterClear = link("2", firstOpen = false)

        store.record(first)
        store.clear()
        assertNull(store.getFirstLink())
        assertNull(store.getLatestLink())

        store.record(afterClear)
        assertEquals(afterClear, store.getFirstLink())
        assertEquals(afterClear, store.getLatestLink())
    }

    @Test
    fun storedLinksSurviveSimulatedAppRestart() {
        val persistentBacking = MemoryStorage()
        val first = link("first", firstOpen = true)
        val latest = link("latest", firstOpen = false)

        val firstLaunchStore = LinkStore(persistentBacking)
        firstLaunchStore.record(first)
        firstLaunchStore.record(latest)

        // Simulate process restart with a brand-new LinkStore reading the same storage.
        val relaunchedStore = LinkStore(persistentBacking)
        assertEquals(first, relaunchedStore.getFirstLink())
        assertEquals(latest, relaunchedStore.getLatestLink())
    }

    @Test
    fun corruptStoredJsonReturnsNullSafely() {
        val storage = MemoryStorage()
        storage.putString(LinkStore.KEY_FIRST_LINK, "{not valid json")
        storage.putString(LinkStore.KEY_LATEST_LINK, "[]")
        val store = LinkStore(storage)
        assertNull(store.getFirstLink())
        assertNull(store.getLatestLink())
    }
}
