package tbn.core

data class Field(
    val name: String,
    val label: String,
    val value: String,
    val options: List<Pair<String, String>>,
    val multiline: Boolean,
    val editable: Boolean,
    val secret: Boolean = false,
)

interface Account {
    suspend fun resume(active: Boolean = true): Boolean
    suspend fun login(email: String, password: String)
    suspend fun logout()
    /** Permanent; the UI asks twice. */
    suspend fun deleteAccount(reason: String)
    suspend fun profileForm(): List<Field>
    suspend fun saveProfile(values: Map<String, String>)
    suspend fun settingsForm(): List<Field>
    suspend fun saveSettings(values: Map<String, String>)
    suspend fun availableNow(): Boolean
    suspend fun setAvailableNow(on: Boolean)
    suspend fun invisible(): Boolean
    suspend fun setInvisible(on: Boolean)
    /** The site's discreet mode: censored photo variants everywhere. */
    suspend fun discreet(): Boolean
    suspend fun setDiscreet(on: Boolean)
    /** Premium only; flips the age display and returns the site's message. */
    suspend fun toggleHideAge(): String
    suspend fun locationDisplay(): String
    suspend fun setLocationDisplay(mode: String)
    suspend fun updateGeoloc(lat: Double, lng: Double, accuracy: Float): String
    suspend fun disableGeoloc()
    suspend fun setFixedPosition(lat: Double, lng: Double): String
}

/** On-device caches as the Settings → Storage page lists them. */
class StorageItem(val name: String, val bytes: Long, val clearable: Boolean)

interface Storage {
    suspend fun usage(): List<StorageItem>
    suspend fun clear(name: String)
}
