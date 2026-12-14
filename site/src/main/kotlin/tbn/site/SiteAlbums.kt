package tbn.site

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

    override suspend fun upload(bytes: ByteArray, name: String, mime: String, private: Boolean) {
        val tmp = withContext(Dispatchers.IO) {
            val id = "o_" + System.currentTimeMillis().toString(36)
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("name", name)
                .addFormDataPart("chunk", "0")
                .addFormDataPart("chunks", "1")
                .addFormDataPart("upload_uid", id)
                .addFormDataPart("file", name, bytes.toRequestBody(mime.toMediaType()))
                .build()
            s.client.newCall(Request.Builder().url(BASE.resolve("version5/_js/plupload/upload.php")!!).post(body).build()).execute().use {
                check(it.isSuccessful) { "upload → ${it.code}" }
                json.parseToJsonElement(it.body!!.string()).jsonObject.getValue("cleanFileName").jsonPrimitive.content
            }
        }
        val r = s.post(
            "actions.php",
            "action" to "v5_addAlbumsData", "type" to if (private) "private" else "public", "filename" to tmp,
            "original_name" to name, "is_video" to if (mime.startsWith("video")) 1 else 0, "title" to "",
        )
        check(r["complete"]?.jsonPrimitive?.content == "1") { "add: $r" }
    }
}
