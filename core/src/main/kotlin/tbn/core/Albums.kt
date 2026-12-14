package tbn.core

data class AlbumItem(val uid: String, val thumb: String, val video: Boolean, val profile: Boolean, val private: Boolean)

class AlbumData(val avatarUid: String, val items: List<AlbumItem>)

interface Albums {
    suspend fun albums(): AlbumData
    suspend fun setAvatar(item: AlbumItem)
    suspend fun move(item: AlbumItem)
    suspend fun remove(item: AlbumItem)
    suspend fun upload(bytes: ByteArray, name: String, mime: String, private: Boolean)
}
