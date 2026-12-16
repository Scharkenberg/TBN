package tbn.site

import java.io.File
import java.util.Date
import kotlinx.coroutines.flow.first
import tbn.core.ListKind
import tbn.core.MapStatus
import tbn.core.MemberFilter
import tbn.core.MemberMode
import tbn.core.VideoFilter

private const val USAGE = "commands (several read-only ones may be joined with commas, e.g. members,map,videos): login, conversations, " +
    "thread <uid>, unread, socket, members, map, videos, rated, profile, people, forms, album, save <path> <file>, post <path> k=v..."

suspend fun main(args: Array<String>) {
    val dir = File("captures").apply { mkdirs() }
    val site = Site(dir, File(dir, "cache").apply { mkdirs() })
    val s = site.session
    val rest = args.drop(1)
    val cmd = args.firstOrNull()
    if (cmd == "login") {
        val props = File("local.properties").readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        site.login(props.getValue("tbn.email"), props.getValue("tbn.password"))
        println("logged in as ${s.uid.value}")
        return
    }
    // presence and ping send no status of their own: they are how the own presence is measured.
    if (cmd in setOf("presence", "ping", "live")) check(site.cachedUid()) { "no cached session" }
    // The tool is not the user: it resumes as inactive, so it never shows them online.
    else check(site.resume(active = false)) { "not logged in" }
    cmd.orEmpty().split(',').forEach { run(site, it, rest, dir) }
    s.client.dispatcher.executorService.shutdown()
    s.client.connectionPool.evictAll()
}

private suspend fun run(site: Site, cmd: String, rest: List<String>, dir: File) {
    val s = site.session
    val started = System.currentTimeMillis()
    println("== $cmd")
    when (cmd) {
        "conversations" -> {
            val heads = site.chat.heads()
            println("${heads.size} conversations")
            site.chat.cards(heads.take(10)).forEach { println("${it.uid} ${it.name} ${it.age} unread=${it.unread} online=${it.online} ${Date(it.lastDate)} | ${it.preview}") }
        }
        "thread" -> {
            val t = site.chat.base(rest[0])
            println("more=${t.hasMore}")
            t.messages.forEach {
                println("${it.id} self=${it.senderUid == s.uid.value} ${it.type} media=${it.mediaRef.isNotEmpty()} video=${it.video} expiring=${it.expiring} viewed=${it.viewed} | ${it.text.take(30)}")
            }
            if (t.hasMore) site.chat.previous(rest[0], t.messages.last()).messages.forEach { println("old ${it.id} ${it.text.take(40)}") }
        }
        "unread" -> site.chat.unread(active = false).let { println("chat=${it.chat} visits=${it.visits} convs=${it.byConversation.size}") }
        "socket" -> {
            site.socket.start()
            println("waiting for notificationsUpdated")
            println("notificationsUpdated: " + site.chat.events.first())
            site.socket.stop()
        }
        "members" -> {
            val uids = site.members.search(MemberFilter()).flatten()
            // Presence of 8 cards per hundred uids in each site list (0 online, 1 today, 2 offline): how each list is ordered.
            for (mode in listOf(MemberMode.Online, MemberMode.All, MemberMode.Suggested)) {
                val list = site.members.search(MemberFilter(mode = mode)).flatten()
                println("$mode ${list.size}: " + list.chunked(100).map { c -> site.members.cards(c.take(8)).joinToString("") { it.presence.ordinal.toString() } }.joinToString(" "))
            }
            println("${uids.size} uids")
            site.members.cards(uids.take(40)).forEach { println("${it.uid} ${it.name} ${it.age} ${it.city} ${it.presence} ${it.pumping} | ${it.seenAt} ${it.seenHours}") }
        }
        "map" -> {
            val users = site.map.users(50.95, 13.6, 51.15, 13.9, MemberFilter())
            println("${users.size} users: " + users.groupingBy { it.status }.eachCount() + " center: ${site.map.center()}")
            val list = site.members.search(MemberFilter()).flatten()
            val t0 = System.currentTimeMillis()
            site.map.distances(false, list, true).let { d -> println("quick: ${d.size} known, ${list.count { it in d }} placed in ${System.currentTimeMillis() - t0} ms") }
            site.map.distances(false, list).let { d -> println("distances: ${d.size} known, ${list.count { it in d }}/${list.size} of the list placed in ${System.currentTimeMillis() - t0} ms; farthest placed ${list.mapNotNull { d[it] }.maxOrNull()?.let { tbn.core.distanceLabel(it) }}") }
            users.filter { it.status == MapStatus.Today || it.status == MapStatus.Offline }.take(3).forEach { u -> site.map.info(u.uid).let { println("info ${it.name} ${it.presence} seen=${it.seenAt}/${it.seenHours}h premium=${it.premium} bio=${it.presentation.isNotEmpty()}") } }
        }
        "videos" -> {
            val uids = site.videos.search(VideoFilter())
            println("${uids.size} videos")
            val cards = site.videos.cards(uids.take(10))
            cards.forEach { println("${it.uid} ${it.uuid} ${it.duration} ${it.userName} ${it.userAge} | ${it.title}") }
            println(site.videos.source(cards.first().uuid).substringAfterLast('_'))
            site.videos.details(cards.first().uid).let { d -> println("${d.summary} | ${d.commentsTitle} | " + d.comments.joinToString { "${it.rating}* ${it.ago}" }) }
        }
        "presence" -> site.map.info(s.uid.value).let { println("${java.time.LocalTime.now()} ${it.presence} | ${it.seenAt} ${it.seenHours}") }
        "live" -> {
            // The socket alone, as Live mode holds it in the background: does it show the user online?
            site.socket.start()
            kotlinx.coroutines.delay(20_000)
            println("socket connected=${site.socket.connected.value}")
            site.map.info(s.uid.value).let { println("${java.time.LocalTime.now()} ${it.presence}") }
            site.socket.stop()
        }
        "ping" -> println("status inactif=1: " + s.status(first = false, active = false).keys)
        "ranked" -> {
            // The first page as the app ranks it: distances must rise card by card.
            val list = site.members.search(MemberFilter()).flatten()
            val d = site.map.distances(false, list)
            val page = site.members.cards(list.sortedBy { d[it] ?: Double.MAX_VALUE }.take(40))
            val km = page.map { d[it.uid] ?: -1.0 }
            println("first: ${page.first().name}; monotonic: ${km.zipWithNext().all { (a, b) -> a <= b }}; " + km.take(12).joinToString { "%.2f".format(it) })
        }
        "rated" -> {
            // Own grades: what the video popin says for each seen video (read-only GETs).
            for (uid in site.videos.search(VideoFilter(visited = "visited")).take(30)) {
                val d = org.jsoup.Jsoup.parse(s.get("version5/popins/user_video.php?overlay&uid=$uid&v=1"))
                println("$uid popin='${d.select("#user_video_popin").attr("class")}' form=${d.select("#user_video_popin_form").size} mine=${d.select("#popin_video_note_stars .bar").attr("style")}")
            }
        }
        "profile" -> {
            val p = site.profiles.profile(s.uid.value)
            println("${p.member.name} ${p.member.age} ${p.member.city} self=${p.self} ${p.serology} photos=${p.photos.size} comments=${p.comments.size} more=${p.moreComments}")
            println("flash texts: " + site.profiles.flashTexts(s.uid.value))
        }
        "people" -> ListKind.entries.forEach { k ->
            val ids = site.people.ids(k)
            println("$k ${ids.size} ids, ${site.people.cards(k, ids.take(10)).size} cards")
        }
        "forms" -> {
            site.profileForm().forEach { println("profile ${it.name} [${it.label}] options=${it.options.size}") }
            site.settingsForm().forEach { println("settings ${it.name} [${it.label}] = ${it.value} options=${it.options.size}") }
            println("available now: ${site.availableNow()}, invisible: ${site.invisible()}, location display: ${site.locationDisplay()}")
            println("premium: ${site.premium()}, age shown: ${site.ageShown()}")
        }
        "save" -> {
            File(dir, rest[1]).writeText(s.get(rest[0]))
            println("saved ${rest[0]} → captures/${rest[1]}")
        }
        "album" -> {
            val items = site.albums.albums().items
            val large = site.albums.largePhotos()
            items.forEach { println("${it.uid} private=${it.private} video=${it.video} uuid=${it.videoUuid} large=${large[it.uid]?.substringBefore('?')?.substringAfterLast('/') ?: "-"}") }
            println("large entries: ${large.size}")
            val profileLarge = site.profiles.largePhotos(s.uid.value)
            site.profiles.profile(s.uid.value).photos.forEach { println("profile ${it.uid} video=${it.video} large=${profileLarge[it.uid]?.substringBefore('?')?.substringAfterLast('/') ?: "-"} thumb=${it.url.substringBefore('?').substringAfterLast('/')}") }
            println("profile large keys: ${profileLarge.keys.take(3)}")
        }
        "post" -> {
            val raw = s.postRaw(rest[0], rest.drop(1).map { it.substringBefore('=') to it.substringAfter('=') })
            File(dir, "last.json").writeText(raw)
            println(raw.take(3000))
        }
        else -> println(USAGE)
    }
    println("   ${System.currentTimeMillis() - started} ms")
}