package tbn.core

/** clear: null when the item cannot be cleared. */
class StorageItem(val name: String, val bytes: Long, val clear: (suspend () -> Unit)?)

interface Storage {
    suspend fun usage(): List<StorageItem>
}