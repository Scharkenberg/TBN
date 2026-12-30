package tbn.core

import java.io.FileNotFoundException
import java.io.IOException

class SessionExpired : IllegalStateException()

/** code: the site's raw error value ("1" = not signed in). */
open class SiteError(message: String, val code: String = "") : IllegalStateException(message)

/** connection_needed with error_fields: only this call is rejected, not the session. */
class Rejected : SiteError("Not available")

fun Throwable.friendly(): String = when (this) {
    is SessionExpired -> "Signed out"
    is SiteError -> message!!
    is FileNotFoundException, is SecurityException -> "Storage access needed"
    is IOException -> "No connection"
    else -> "Something went wrong"
}