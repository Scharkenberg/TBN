package tbn.core

import java.io.IOException

class SessionExpired : IllegalStateException("Signed out")

class SiteError(message: String) : IllegalStateException(message)

/** One line for the user; the raw exception stays in logcat via the caller if needed. */
fun Throwable.friendly(): String = when (this) {
    is SessionExpired -> "You were signed out"
    is SiteError -> "The site said: $message"
    is IOException -> "No connection"
    else -> "Something went wrong"
}
