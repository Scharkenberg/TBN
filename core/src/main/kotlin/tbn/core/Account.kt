package tbn.core

data class Field(
    val name: String,
    val label: String,
    val value: String,
    val options: List<Pair<String, String>>,
    val multiline: Boolean,
    val editable: Boolean,
)

interface Account {
    suspend fun resume(): Boolean
    suspend fun login(email: String, password: String)
    suspend fun profileForm(): List<Field>
    suspend fun saveProfile(values: Map<String, String>)
    suspend fun settingsForm(): List<Field>
    suspend fun saveSettings(values: Map<String, String>)
    suspend fun availableNow(): Boolean
    suspend fun setAvailableNow(on: Boolean)
}
