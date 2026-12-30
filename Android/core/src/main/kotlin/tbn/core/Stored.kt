package tbn.core

/**
 * Filters as stored over restarts: one `key=value` line per field, sets comma-joined. The search keyword is not kept;
 * a missing or unknown value falls back to the default, so an older stored line still reads.
 */
private fun fields(s: String) = s.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

private fun Map<String, String>.set(key: String) = this[key]?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

fun MemberFilter.stored(): String = listOf(
    "mode=${mode.name}", "pumping=${pumping.joinToString(",")}", "mobility=${mobility.joinToString(",")}", "minAge=$minAge",
    "maxAge=$maxAge", "city=$city", "username=$username", "favoritesOf=$favoritesOf",
).joinToString("\n")

fun memberFilterOf(s: String): MemberFilter {
    val f = fields(s)
    val d = MemberFilter()
    return MemberFilter(
        mode = MemberMode.entries.find { it.name == f["mode"] } ?: d.mode,
        pumping = f.set("pumping"),
        mobility = f.set("mobility"),
        minAge = f["minAge"]?.toIntOrNull() ?: d.minAge,
        maxAge = f["maxAge"]?.toIntOrNull() ?: d.maxAge,
        city = f["city"].orEmpty(),
        username = f["username"].orEmpty(),
        favoritesOf = f["favoritesOf"] == "true",
    )
}

fun VideoFilter.stored(): String = listOf("order=$order", "visited=$visited", "minAge=$minAge", "maxAge=$maxAge").joinToString("\n")

fun videoFilterOf(s: String): VideoFilter {
    val f = fields(s)
    val d = VideoFilter()
    return VideoFilter(
        order = f["order"] ?: d.order,
        visited = f["visited"] ?: d.visited,
        minAge = f["minAge"]?.toIntOrNull() ?: d.minAge,
        maxAge = f["maxAge"]?.toIntOrNull() ?: d.maxAge,
    )
}

/** One line for a cache key: the stored form plus the keyword. */
fun MemberFilter.key() = stored().replace('\n', '&') + "&keyword=$keyword"

fun VideoFilter.key() = stored().replace('\n', '&') + "&keyword=$keyword"
