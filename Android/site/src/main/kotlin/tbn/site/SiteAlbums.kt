package tbn.site

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.Serializable
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okio.BufferedSink
import tbn.core.AlbumData
import tbn.core.AlbumItem
import tbn.core.Albums
import tbn.core.SiteError
import tbn.core.Upload

private const val CHUNK = 1 shl 20

/** The first [size] of [bytes], sent in small steps; [sent] hears how far it is. */
private class Chunk(private val type: MediaType, private val bytes: ByteArray, private val size: Int, private val sent: (Int) -> Unit) : RequestBody() {
    override fun contentType() = type

    override fun contentLength() = size.toLong()

    override fun writeTo(sink: BufferedSink) {
        for (at in 0 until size step 8192) {
            val n = minOf(8192, size - at)
            sink.write(bytes, at, n)
            sent(at + n)
        }
    }
}

class SiteAlbums(private val s: Session) : Albums {
    @Serializable
    private class Item(val uid: String, val thumbnail: String, val type: String, val video_uuid: String = "")

    @Volatile override var last: AlbumData? = null
        private set

    fun reset() {
        last = null
    }

    override suspend fun albums(): AlbumData {
        val r = s.post("actions.php", "action" to "v5_getAlbumsDatas")
        fun list(key: String, private: Boolean) = r.getValue(key).decode<List<Item>>().filter { it.uid.isNotEmpty() }
            .map { AlbumItem(it.uid, it.thumbnail, it.video_uuid.isNotEmpty(), private, it.video_uuid) }
        return AlbumData(r.str("avatar_uid"), list("photos_public", false) + list("photos_private", true)).also { last = it }
    }

    override suspend fun videoUrl(item: AlbumItem) = videoSource(s, item.videoUuid)

    /** The own album as the album page opens it: public and private separately. */
    override suspend fun largePhotos() = coroutineScope {
        val public = async { largePhotos(s, "uid=self&type=public") }
        largePhotos(s, "uid=self&type=private") + public.await()
    }

    private suspend fun fileAction(action: String, uid: String) {
        s.post("actions.php", "action" to action, "file_uid" to uid).done()
    }

    override suspend fun setAvatar(item: AlbumItem) = fileAction("user_to_avatar", item.uid)

    override suspend fun move(item: AlbumItem) = fileAction(if (item.private) "privatePhotos_toPublic" else "photos_toPrivate", item.uid)

    override suspend fun remove(item: AlbumItem) = fileAction(if (item.private) "privatePhotos_remove" else "user_remove_photo", item.uid)

    override suspend fun rotate(item: AlbumItem) = fileAction(if (item.private) "privatePhotos_rotate" else "user_rotate_photo", item.uid)

    /** plupload: 1 MB chunks under one name; the last reply carries cleanFileName. */
    override suspend fun upload(file: Upload, private: Boolean, onProgress: (Float) -> Unit) {
        require(file.size > 0)
        val id = "o_" + System.currentTimeMillis().toString(36)
        val unique = id + "." + file.name.substringAfterLast('.')
        val chunks = ((file.size + CHUNK - 1) / CHUNK).toInt()
        val buffer = ByteArray(CHUNK)
        var clean = ""
        withContext(Dispatchers.IO) { file.open() }.use { input ->
            for (i in 0 until chunks) {
                currentCoroutineContext().ensureActive()
                val n = withContext(Dispatchers.IO) {
                    var n = 0
                    while (n < CHUNK) {
                        val read = input.read(buffer, n, CHUNK - n)
                        if (read < 0) break
                        n += read
                    }
                    n
                }
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("name", unique)
                    .addFormDataPart("chunk", "$i")
                    .addFormDataPart("chunks", "$chunks")
                    .addFormDataPart("upload_uid", id)
                    .addFormDataPart("file", "blob", Chunk(file.mime.toMediaType(), buffer, n) { onProgress((i.toLong() * CHUNK + it) * 100 / file.size / 100f) })
                    .build()
                val reply = json.parseToJsonElement(s.send("version5/_js/plupload/upload.php", body)).jsonObject
                clean = reply.str("cleanFileName").ifEmpty { clean }
            }
            // The size was wrong if anything is left.
            if (withContext(Dispatchers.IO) { input.read() } >= 0) throw SiteError("Upload failed")
        }
        if (clean.isEmpty()) throw SiteError("Upload rejected")
        s.post(
            "actions.php",
            "action" to "v5_addAlbumsData", "type" to if (private) "private" else "public", "filename" to clean,
            "original_name" to file.name, "is_video" to if (file.mime.startsWith("video")) 1 else 0, "title" to "",
        ).done()
    }
}