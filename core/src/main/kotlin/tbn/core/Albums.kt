package tbn.core

import java.io.InputStream

/** videoUuid: empty for photos. */
data class AlbumItem(val uid: String, val thumb: String, val video: Boolean, val private: Boolean, val videoUuid: String)

class AlbumData(val avatarUid: String, val items: List<AlbumItem>)

interface Albums {
    suspend fun albums(): AlbumData
    /** The last answer of [albums], in memory. */
    val last: AlbumData?
    suspend fun setAvatar(item: AlbumItem)
    suspend fun move(item: AlbumItem)
    suspend fun remove(item: AlbumItem)
    /** Quarter turn clockwise. */
    suspend fun rotate(item: AlbumItem)
    suspend fun upload(file: Upload, private: Boolean, onProgress: (Float) -> Unit)
    /** The MP4 the site plays for an album video. */
    suspend fun videoUrl(item: AlbumItem): String
    /** Full-size signed URLs of the own photos by uid. */
    suspend fun largePhotos(): Map<String, String>
}

/** size: for the chunk count. */
class Upload(val name: String, val mime: String, val size: Long, val open: () -> InputStream)