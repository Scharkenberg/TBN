package tbn.core

data class Field(
    val name: String,
    val label: String,
    val value: String,
    val options: List<Pair<String, String>>,
    val multiline: Boolean,
    val editable: Boolean,
    val secret: Boolean,
)

/** The site's switches as last read; null where never. */
class Switches(val available: Boolean?, val invisible: Boolean?, val premium: Boolean, val ageShown: Boolean?)

interface Account {
    suspend fun resume(active: Boolean = true): Boolean
    suspend fun login(email: String, password: String)
    suspend fun logout()
    suspend fun deleteAccount(reason: String)
    suspend fun profileForm(): List<Field>
    suspend fun saveProfile(values: Map<String, String>)
    suspend fun settingsForm(): List<Field>
    suspend fun saveSettings(values: Map<String, String>)
    /** What the reads below last said, without waiting. */
    fun lastSwitches(): Switches
    suspend fun availableNow(): Boolean
    suspend fun setAvailableNow(on: Boolean)
    suspend fun invisible(): Boolean
    suspend fun setInvisible(on: Boolean)
    /** Censored photo variants everywhere. */
    suspend fun discreet(): Boolean
    suspend fun setDiscreet(on: Boolean)
    /** The account has premium status; some options need it. */
    suspend fun premium(): Boolean
    /** Whether the profile shows the age; hiding it needs premium. */
    suspend fun ageShown(): Boolean
    suspend fun setAgeShown(show: Boolean)
    suspend fun locationDisplay(): String
    suspend fun setLocationDisplay(mode: String)
    suspend fun updateGeoloc(lat: Double, lng: Double, accuracy: Float): String
    suspend fun disableGeoloc()
    suspend fun setFixedPosition(lat: Double, lng: Double): String
}

/** The site's location display modes. */
val locationModes = listOf("real", "approximative", "ghost")