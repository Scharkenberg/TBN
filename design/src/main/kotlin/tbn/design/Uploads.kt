package tbn.design

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import tbn.core.Upload

/** size stays -1 when neither the provider nor the descriptor knows it. */
fun Context.uploadOf(uri: Uri): Upload {
    var name = "upload"
    var size = -1L
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) {
            name = it.getString(0) ?: name
            if (!it.isNull(1)) size = it.getLong(1)
        }
    }
    if (size < 0) size = contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1
    val mime = contentResolver.getType(uri) ?: "application/octet-stream"
    if ('.' !in name) name += "." + mime.substringAfter('/')
    return Upload(name, mime, size) { contentResolver.openInputStream(uri)!! }
}