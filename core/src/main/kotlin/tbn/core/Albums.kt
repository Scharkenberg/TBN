package tbn.core

import java.io.InputStream

data class AlbumItem(val uid: String, val thumb: String, val video: Boolean, val private: Boolean)

class AlbumData(val avatarUid: String, val items: List<AlbumItem>)

interface Albums {
    suspend fun albums(): AlbumData
    suspend fun setAvatar(item: AlbumItem)
    suspend fun move(item: AlbumItem)
    suspend fun remove(item: AlbumItem)
    /** Quarter turn clockwise. */
    suspend fun rotate(item: AlbumItem)
    suspend fun upload(file: Upload, private: Boolean, onProgress: (Float) -> Unit)
}

/** size: for the chunk count. */
class Upload(val name: String, val mime: String, val size: Long, val open: () -> InputStream)