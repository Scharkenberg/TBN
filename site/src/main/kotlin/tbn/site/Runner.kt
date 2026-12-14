package tbn.site

import kotlinx.coroutines.flow.first
import java.io.File

suspend fun main(args: Array<String>) {
    val dir = File("captures").apply { mkdirs() }
    val props = File("local.properties").readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    val site = Site(dir)
    val s = site.session
    val rest = args.drop(1)
    val cmd = args.firstOrNull()
    if (cmd == "login") {
        site.login(props.getValue("tbn.email"), props.getValue("tbn.password"))
        println("logged in as ${s.myUid}")
        return
    }
    check(site.resume()) { "not logged in" }
    when (cmd) {
        "conversations" -> {
            val heads = site.chat.heads()
            println("${heads.size} conversations")
            site.chat.cards(heads.take(10)).forEach { println("${it.uid} ${it.name} ${it.age} unread=${it.unread} online=${it.online} ${java.util.Date(it.lastDate)} | ${it.preview}") }
        }
        "thread" -> {
            val t = site.chat.base(rest[0])
            println("more=${t.hasMore}")
            t.messages.forEach { println("${it.id} self=${it.senderUid == s.myUid} ${it.type} media=${it.mediaRef.isNotEmpty()} video=${it.video} expiring=${it.expiring} viewed=${it.viewed} | ${it.text.take(30)}") }
            t.messages.firstOrNull { it.expiring && it.senderUid == s.myUid }?.let { println("own short url: " + site.chat.mediaUrl(rest[0], "", it).substringBefore('?')) }
            if (t.hasMore) site.chat.previous(rest[0], t.messages.last()).messages.forEach { println("old ${it.id} ${it.text.take(40)}") }
        }
        "counters" -> site.chat.counters(active = false).let { println("chat=${it.chat} visits=${it.visits} convs=${it.unread.size}") }
        "socket" -> {
            site.socket.start()
            println("waiting for notificationsUpdated…")
            println("notificationsUpdated: " + site.chat.notifications().first())
            site.socket.stop()
        }
        "members" -> {
            val uids = site.members.search(tbn.core.MemberFilter())
            println("${uids.size} uids; online: ${site.members.search(tbn.core.MemberFilter(mode = tbn.core.MemberMode.Online)).size}; blowee+host in Berlin: ${site.members.search(tbn.core.MemberFilter(pumping = setOf("pumped", "both"), mobility = setOf("recieve"), city = "Berlin", country = "DE")).size}")
            site.members.cards(uids.take(40)).forEach { println("${it.uid} ${it.name} ${it.age} ${it.city} ${it.presence} photos=${it.photos} ${it.pumping} | ${it.lastSeen} | ${it.avatar.substringBefore('?')}") }
        }
        "map" -> {
            val users = site.map.users(50.95, 13.6, 51.15, 13.9)
            println("${users.size} users: " + users.groupingBy { it.icon }.eachCount() + " avatar: " + users.first { it.avatar.isNotEmpty() }.avatar.substringBefore('?'))
            site.map.info(users.first().uid).let { println("${it.uid} ${it.name} ${it.age} ${it.city} ${it.presence} ${it.avatar.substringBefore('?')}") }
        }
        "videos" -> {
            val uids = site.videos.search(tbn.core.VideoFilter())
            println("${uids.size} videos")
            val cards = site.videos.cards(uids.take(10))
            cards.forEach { println("${it.uid} ${it.uuid} ${it.duration} ${it.userName} ${it.userAge} online=${it.online} | ${it.title}") }
            println(site.videos.source(cards.first().uuid).substringAfterLast('_'))
            site.videos.details("KkVZebl8tKF8ln2ioSPU").let { d -> println("${d.summary} | ${d.commentsTitle} | " + d.comments.joinToString { "${it.rating}* ${it.ago}" }) }
        }
        "profile" -> {
            val p = site.profiles.profile(s.myUid)
            println("${p.member.name} ${p.member.age} ${p.member.city} self=${p.self} ${p.serology} photos=${p.photos.size} videos=${p.photos.count { it.video }} comments=${p.comments.size} more=${p.moreComments} socials=${p.socials.size}")
            println("more: " + site.profiles.moreComments(s.myUid, p.comments.size).let { "${it.first.size} has_more=${it.second}" })
            println("flash texts: " + site.profiles.flashTexts(s.myUid))
            site.profiles.largePhotos(s.myUid).let { m -> println("large: ${m.size} " + m.values.firstOrNull()?.substringBefore('?')?.substringAfterLast('/')) }
            p.photos.firstOrNull { it.video }?.let { println("video: " + site.profiles.videoUrl(it).substringAfterLast('_')) }
        }
        "people" -> tbn.core.ListKind.entries.forEach { k ->
            val ids = site.people.ids(k)
            val cards = site.people.cards(k, ids.take(10))
            println("$k ${ids.size} ids, ${cards.size} cards: " + cards.take(3).joinToString { "${it.presence} ${it.ago} unread=${it.unread} avatar=${it.avatar.isNotEmpty()}" })
        }
        "forms" -> {
            site.profileForm().forEach { println("profile ${it.name} [${it.label}] options=${it.options.size} " + if (it.name in setOf("pumping", "mobility", "serologie", "age", "city")) it.value else "<${it.value.length}>") }
            site.settingsForm().forEach { println("settings ${it.name} [${it.label}] = ${it.value} options=${it.options.size}") }
            println("available now: ${site.availableNow()}, invisible: ${site.invisible()}, location display: ${site.locationDisplay()}")
            site.albums.albums().let { a -> println("albums: ${a.items.count { !it.private }} public, ${a.items.count { it.private }} private, videos ${a.items.count { it.video }}, profile=${a.items.count { it.profile }}") }
        }
        "save" -> {
            File(dir, rest[1]).writeText(s.getAsync(rest[0]))
            println("saved ${rest[0]} → captures/${rest[1]}")
        }
        "post" -> {
            val raw = s.postRaw(rest[0], rest.drop(1).map { it.substringBefore('=') to it.substringAfter('=') })
            File(dir, "last.json").writeText(raw)
            println(raw.take(3000))
        }
        else -> println("commands: login, conversations, thread <uid>, counters, socket, members, save <path> <file>, post <path> k=v...")
    }
    s.client.dispatcher.executorService.shutdown()
    s.client.connectionPool.evictAll()
}

