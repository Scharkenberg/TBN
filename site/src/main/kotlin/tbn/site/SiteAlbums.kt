package tbn.site

import tbn.core.Upload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tbn.core.AlbumData
import tbn.core.AlbumItem
import tbn.core.Albums

private const val CHUNK = 1 shl 20

class SiteAlbums(private val s: Session) : Albums {
    @Serializable
    private class Item(val uid: String, val thumbnail: String, val type: String, val is_profile: Int = 0)

    override suspend fun albums(): AlbumData {
        val r = s.post("actions.php", "action" to "v5_getAlbumsDatas")
        fun list(key: String, private: Boolean) = s.decode<List<Item>>(r.getValue(key)).filter { it.uid.isNotEmpty() }
            .map { AlbumItem(it.uid, it.thumbnail, it.type == "video", it.is_profile == 1, private) }
        return AlbumData(r.str("avatar_uid"), list("photos_public", false) + list("photos_private", true))
    }

    private suspend fun act(action: String, uid: String) {
        val r = s.post("actions.php", "action" to action, "file_uid" to uid)
        check(r["complete"]?.jsonPrimitive?.content == "1") { "$action: $r" }
    }

    override suspend fun setAvatar(item: AlbumItem) = act("user_to_avatar", item.uid)

    override suspend fun move(item: AlbumItem) = act(if (item.private) "privatePhotos_toPublic" else "photos_toPrivate", item.uid)

    override suspend fun remove(item: AlbumItem) = act(if (item.private) "privatePhotos_remove" else "user_remove_photo", item.uid)

    override suspend fun rotate(item: AlbumItem) = act(if (item.private) "privatePhotos_rotate" else "user_rotate_photo", item.uid)

    /** plupload protocol as the site uses it: 1 MB chunks of one unique name, the last reply carries cleanFileName. */
    override suspend fun upload(file: Upload, private: Boolean, onProgress: (Float) -> Unit) {
        val tmp = withContext(Dispatchers.IO) {
            val id = "o_" + System.currentTimeMillis().toString(36)
            val unique = id + "." + file.name.substringAfterLast('.', "jpg")
            val chunks = maxOf(1, ((file.size + CHUNK - 1) / CHUNK).toInt())
            val buffer = ByteArray(CHUNK)
            var clean = ""
            file.open().use { input ->
                for (i in 0 until chunks) {
                    var n = 0
                    while (n < CHUNK) {
                        val read = input.read(buffer, n, CHUNK - n)
                        if (read < 0) break
                        n += read
                    }
                    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("name", unique)
                        .addFormDataPart("chunk", "$i")
                        .addFormDataPart("chunks", "$chunks")
                        .addFormDataPart("upload_uid", id)
                        .addFormDataPart("file", "blob", buffer.toRequestBody(file.mime.toMediaType(), 0, n))
                        .build()
                    s.client.newCall(Request.Builder().url(BASE.resolve("version5/_js/plupload/upload.php")!!).post(body).build()).execute().use {
                        check(it.isSuccessful) { "upload → ${it.code}" }
                        clean = (json.parseToJsonElement(it.body!!.string()).jsonObject["cleanFileName"]?.jsonPrimitive?.content).orEmpty().ifEmpty { clean }
                    }
                    onProgress((i + 1f) / chunks)
                }
            }
            clean.ifEmpty { throw tbn.core.SiteError("upload not accepted") }
        }
        val r = s.post(
            "actions.php",
            "action" to "v5_addAlbumsData", "type" to if (private) "private" else "public", "filename" to tmp,
            "original_name" to file.name, "is_video" to if (file.mime.startsWith("video")) 1 else 0, "title" to "",
        )
        check(r["complete"]?.jsonPrimitive?.content == "1") { "add: $r" }
    }
}
