package tbn.core

interface Account {
    suspend fun resume(): Boolean
    suspend fun login(email: String, password: String)
}
