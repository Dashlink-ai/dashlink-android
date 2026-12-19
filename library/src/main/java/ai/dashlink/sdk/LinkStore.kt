package ai.dashlink.sdk

/**
 * Local persistence for the first and latest non-null resolved [PendingDynamicLink].
 *
 * Kept free of Android types so persistence semantics can be unit-tested on the JVM.
 * [Dashlink] backs it with private SharedPreferences.
 */
internal class LinkStore(private val storage: KeyValueStorage) {
    interface KeyValueStorage {
        fun getString(key: String): String?
        fun putString(key: String, value: String)
        fun remove(key: String)
    }

    @Synchronized
    fun record(link: PendingDynamicLink) {
        val serialized = link.toJsonObject().toString()
        if (storage.getString(KEY_FIRST_LINK) == null) {
            storage.putString(KEY_FIRST_LINK, serialized)
        }
        storage.putString(KEY_LATEST_LINK, serialized)
    }

    fun getFirstLink(): PendingDynamicLink? =
        storage.getString(KEY_FIRST_LINK)?.let { PendingDynamicLink.fromStoredJson(it) }

    fun getLatestLink(): PendingDynamicLink? =
        storage.getString(KEY_LATEST_LINK)?.let { PendingDynamicLink.fromStoredJson(it) }

    @Synchronized
    fun clear() {
        storage.remove(KEY_FIRST_LINK)
        storage.remove(KEY_LATEST_LINK)
    }

    companion object {
        const val KEY_FIRST_LINK = "first_link_json"
        const val KEY_LATEST_LINK = "latest_link_json"
    }
}
