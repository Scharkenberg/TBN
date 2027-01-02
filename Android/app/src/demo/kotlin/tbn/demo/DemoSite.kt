package tbn.demo

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.util.Log
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.util.Date
import java.util.Locale
import java.util.Collections
import java.util.TimeZone
import kotlin.random.Random
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.blackholeSink
import okio.Buffer
import okio.buffer
import okio.Throttler
import org.json.JSONArray
import org.json.JSONObject
import tbn.app.App
import tbn.core.ChatEvent
import tbn.core.Event
import tbn.core.WEBCAM_REQUEST
import tbn.site.offline

class DemoStart : ContentProvider() {
    override fun onCreate(): Boolean {
        offline = DemoSite(context!!)
        return true
    }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

private const val HOST = "https://www.theblowers.com"
private const val ME = "u0"
/** Marks a message of the other member among those that came since the start. */
private const val THEIRS = "<"
private const val PHOTO = "[photo]"
private const val BOOSTED = 9
private const val MODERATOR = 12
private const val LAT = 51.05
private const val LNG = 13.74

private class Person(val i: Int) {
    private val r = Random(i + 7)
    val uid = "u$i"
    val name = if (i == 0) "Demo" else names[i % names.size] + if (i < names.size) "" else "${i / names.size + 1}"
    val age = 20 + r.nextInt(50)
    val city = cities[r.nextInt(cities.size)]
    // Two live at one address.
    val lat = LAT + (r.nextDouble() - 0.5).let { if (i in 6..7) 0.1 else it } * 0.12
    val lng = LNG + (r.nextDouble() - 0.5).let { if (i in 6..7) 0.1 else it } * 0.2
    val state = if (i == 0) "online" else listOf("online", "last24h", "last24h", "")[r.nextInt(4)]
    val seen = when (state) { "online" -> "currently online"; "last24h" -> "online ${1 + r.nextInt(20)} hours ago"; else -> "online ${2 + r.nextInt(9)} days ago" }
    val marks = listOf("is_premium", "is_certified", "is_new", "dispo_now").filter { r.nextInt(4) == 0 }.joinToString(" ") + if (i == BOOSTED) " is_boosted" else if (i == MODERATOR) " is_moderator" else ""
    val bio = bios[r.nextInt(bios.size)]
    val photos = 1 + r.nextInt(8)
    var favorite = r.nextInt(5) == 0

    fun card(kind: String, more: String = "") = """<div class="$kind $state $marks ${if (favorite) "is_favorite" else ""} ${if (i == 0) "self" else ""}" data-user-uid="$uid">
        <div class="uc_name"><span class="pseudo">$name</span> <span class="age">$age</span></div><div class="uc_loc"><span class="uc_city">$city</span></div>
        <div class="uc_avatar"><img src="${picture("avatar", i * 10, "medium")}"></div><span class="uc_pref pumping">Hiker</span><span class="uc_pref mobility">by train</span>
        <span class="uc_pref serologie">Level: beginner</span><div class="uc_presentation"><span class="pTxt">$bio</span></div><div class="last_connection_date">$seen</div>$more</div>"""
}

private val names = listOf(
    "Demo", "Anna", "Ben", "Clara", "David", "Emil", "Frieda", "Gustav", "Hanna", "Ida", "Jonas", "Karl", "Lena", "Mika", "Nora", "Oskar", "Paula",
    "Quentin", "Rosa", "Samuel", "Tilda", "Ulrich", "Vera", "Wilma", "Xaver", "Yara", "Zeno", "Maximilian-Alexander", "Bo", "Christina_from_the_hills",
)
private val cities = listOf("Dresden", "Pirna", "Meissen", "Radebeul", "Freital", "Brandenburg an der Havel", "Leipzig")
private val bios = listOf(
    "Out in the hills most weekends. Tell me your favourite trail! #hiking #coffee",
    "Baking bread, growing tomatoes and always looking for a good book. #baking #books",
    "Photographer of clouds.",
    "New in town and curious about the river path, the old quarter and the best place for cake. I like board games, long train rides, quiet museums and loud concerts. #boardgames #trains #museums",
    "",
)
private val lines = listOf(
    "Hello!", "Have you been up the hill this week?", "The view was lovely, a bit foggy in the morning though.", "Shall we take the 9:15 train?",
    "Yes, see you at platform 3", "I will bring sandwiches and the map. The path along the river is closed, so we go over the meadow and through the wood.", "Great 👍", "[e:3]",
)

/** The site's discreet mode: it applies a second after the switch, and names censored files while on. */
private var discreetAt = 0L

// The own album.
private var shown = 11
private var hidden = 4
private var discreetTo = false
private val discreet get() = if (System.currentTimeMillis() - discreetAt > 1_000) discreetTo else !discreetTo

private fun picture(kind: String, n: Int, file: String) = "$HOST/gphoto/$kind/p$n/${if (discreet) "censored" else file}.webp?ts=1&sig=demo"
private val paris = TimeZone.getTimeZone("Europe/Paris")
private fun date(t: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply { timeZone = paris }.format(Date(t))

/** Answers every request of the app by itself, in the site's own formats; nothing ever goes out. */
private class DemoSite(private val context: Context) : Interceptor {
    private val people = List(90, ::Person)
    private val start = System.currentTimeMillis()
    private var signedIn = true
    /** The own position: where the app last said it is. */
    private var here = LAT to LNG
    private val sent = HashMap<String, MutableList<String>>()
    /** Chats opened with members beyond the first 40: listed without a message, and without a card, until one is sent. */
    private val opened = sortedSetOf<Int>()
    /** Videos played here, for Seen and Unseen. */
    private val watched = Collections.synchronizedSet(HashSet<String>())
    private val unread = HashMap<String, Int>().apply { for (i in 1..40) if (i % 3 == 0) put("c$i", i % 5 + 1) }
    private val sentAt = HashMap<String, Long>()
    private val times = HashMap<String, MutableList<Long>>()
    /** One message comes after a minute, without an event: only the status tells of it. */
    private var came = false

    // As a signed-in phone has it: the next start opens on the stored session.
    init {
        File(context.filesDir, "cookies.txt").createNewFile()
    }

    private fun arrive() {
        if (came || System.currentTimeMillis() - start < 60_000) return
        came = true
        add("c5", THEIRS + "Are you coming along on Sunday?")
        unread["c5"] = 1
    }

    private fun add(c: String, text: String) {
        sent.getOrPut(c) { mutableListOf() } += text
        sentAt[c] = System.currentTimeMillis()
        times.getOrPut(c) { mutableListOf() } += sentAt[c]!!
    }

    private fun mine(c: String) = sent[c]?.run { !last().startsWith(THEIRS) } ?: (c.drop(1).toInt() % 3 == 1)
    private fun lastDate(c: String) = date(sentAt[c] ?: c.drop(1).toInt().let { start - it * it * 1_900_000L })
    private fun lastSeen(c: String) = date(start - c.drop(1).toInt() * 2_700_000L)

    private fun chatCard(c: String): String {
        val p = person("u" + c.drop(1))
        val receipt = if (mine(c)) """<span class="dic_read_infos ${if (c in sent || p.i % 2 == 0) "not_read" else ""}"></span>""" else ""
        return """<div class="di_card ${p.state} ${if (p.favorite) "is_favorite" else ""} ${if (mine(c)) "self" else ""}" data-uid="$c" data-user-uid="${p.uid}" data-lastMessageDate="${lastDate(c)}" data-lastConnection="${lastSeen(c)}">
            ${unread[c]?.let { """<div class="dic_notifs">$it</div>""" }.orEmpty()}<div class="dic_avatar" style="background-image:url(${picture("avatar", p.i * 10, "medium")})"></div>
            <span class="pseudo">${p.name}</span><span class="age">${p.age}</span><div class="dic_message">$receipt${sent[c]?.last()?.removePrefix(THEIRS) ?: lines[(p.i + 7) % 7]}</div></div>"""
    }

    private fun person(uid: String) = people[uid.drop(1).toIntOrNull()?.coerceIn(people.indices) ?: 0]
    private fun list(items: Iterable<Any?>) = JSONArray(items.toList())
    private fun obj(vararg p: Pair<String, Any?>) = JSONObject(p.toMap())

    /** A slow or dead network to test on: adb shell settings put global tbn_net <ms per request, -1 for none>. */
    override fun intercept(chain: Interceptor.Chain): Response {
        val net = Settings.Global.getInt(context.contentResolver, "tbn_net", 0)
        // The live connection, as far as the app can tell, stands and falls with it.
        (context.applicationContext as App).site.socket.connected.value = net >= 0
        if (net < 0) throw IOException("No network")
        Thread.sleep(net.toLong())
        val url = chain.request().url
        val path = url.encodedPath
        val form = chain.request().body as? FormBody
        val fields = form?.let { f -> (0 until f.size).groupBy({ f.name(it).removeSuffix("[]") }, { f.value(it) }) }.orEmpty()
        fun field(name: String) = fields[name]?.firstOrNull().orEmpty()
        if ("/gphoto/" !in path && "/smiley/" !in path) Log.d("TBN-demo", "$path ${field("action")}" + if (path.endsWith("record_visit")) " ${field("uid")} by ${field("tako")}" else "")
        val (type, body) = when {
            "/gphoto/" in path -> "image/png" to draw(path)
            "/smiley/" in path -> "image/png" to smiley()
            // An upload, slowly, for its progress to be seen.
            path.endsWith("upload.php") -> {
                Throttler().apply { bytesPerSecond(400_000, 1024, 4096) }.sink(blackholeSink()).buffer().use { chain.request().body!!.writeTo(it) }
                "application/json" to """{"cleanFileName":"demo.jpg"}""".toByteArray()
            }
            path.endsWith("clip.mp4") -> "video/mp4" to context.assets.open("clip.mp4").readBytes()
            // Google's part of the site's pushes.
            url.host.endsWith("googleapis.com") -> "application/json" to """{"fid":"f","refreshToken":"r","authToken":{"token":"a"},"token":"demo"}""".toByteArray()
            // A chat's photo, whole.
            url.queryParameter("conversation_uid") != null -> url.queryParameter("file_id")!!.let { "text/html" to """<div data-post_id="$it" data-filePath="${picture("public-photo", photoOf(it), "large")}"></div>""".toByteArray() }
            chain.request().method == "GET" -> "text/html" to page(path, url.queryParameter("uid") ?: url.queryParameter("vars").orEmpty().substringAfter("|")).toByteArray()
            else -> "application/json" to obj("results" to reply(path, field("action"), fields, ::field).put("complete", 1)).toString().toByteArray()
        }
        return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(
            // On a slow network a video takes its time.
            if (net > 0 && type == "video/mp4") Throttler().apply { bytesPerSecond(body.size / 6L, 1024, 4096) }.source(Buffer().write(body)).buffer().asResponseBody(type.toMediaType(), body.size.toLong())
            else body.toResponseBody(type.toMediaType()),
        ).build()
    }

    private fun page(path: String, uid: String): String = when {
        path.endsWith("disconnect") -> "".also { signedIn = false }
        path.endsWith("runtime_tokens") -> """{"csrf_token":"demodemodemo","login_sig":"demo"}"""
        path.endsWith("map_style.php") ->
            """{"version":8,"sources":{},"layers":[{"id":"ground","type":"background","paint":{"background-color":"#7d8f86"}}]}"""
        path.endsWith("edit-profile") -> """<body class="user_is_premium"><form id="inscription_form">
            ${line("Username", "pseudo", "Demo")}${line("Email", "email", "demo@example.org")}<div class="line"><label>About you</label><textarea name="presentation">${bios[0]}</textarea></div>
            <div class="line birthyear show_age"><label>Age</label><input type="text" name="age" value="30"></div>${line("City", "city", "Dresden")}
            <div class="line"><label>I am</label><select name="pumping"><option value="a" selected>Hiker</option><option value="b">Cyclist</option></select></div></form>"""
        path.endsWith("reglages") -> """<body class="user_is_premium ${if (discreet) "discretMode" else ""}"><form id="reglages_form"><div class="line"><label>Sound in chats</label>
            <select name="chat_sound"><option value="1" selected>On</option><option value="0">Off</option></select></div><div class="line"><label>Language</label>
            <select name="lang_id"><option value="1" selected>English</option><option value="2">German</option></select></div></form>"""
        path.endsWith("mapSelfDisplaySetting.php") -> """<div class="map_display_option real selected"></div>"""
        path.endsWith("user_profil.php") -> person(uid).run { card("u_card", (if (i % 3 != 0) "" else """<span class="uc_sns"><a href="https://x.com/demo_$i" class="uc_twitter_name">demo_$i</a><a href="https://www.instagram.com/demo_$i/" class="uc_instagram_name">demo_$i</a></span>""") + """<div class="uc_comments_title">${i % 4} testimonies</div>""" + comments(i % 4, "comment")) + """<script>datas.tako = "$uid"; datas.toka = "$uid"</script>""" }
        path.endsWith("user_galerie.php") -> (listOf(-1) + (1 until person(uid).photos)).joinToString("") {
            """<div data-uid="${if (it < 0) "first" else "ph$it"}" data-filePath="${picture("public-photo", person(uid).i * 10 + maxOf(it, 0), "large")}"></div>"""
        }
        path.endsWith("chat_conversation.php") -> person(uid).run {
            if (i > 40) opened += i
            """<div class="other_user_new">1</div><form class="chat_conversation_form" data-uid="c$i"></form>"""
        }
        path.endsWith("user_position.php") -> person(uid).run { "this.lat = $lat; this.lng = $lng;" }
        path.endsWith("confirm_flash.php") -> """<div data-value="1">Hello there!</div><div data-value="2">Nice pictures</div><script>datas.tako = "1"; datas.toka = "1"; user_pseudo = "Demo"</script>"""
        else -> "<body>"
    }

    private fun line(label: String, name: String, value: String) = """<div class="line"><label>$label</label><input type="text" name="$name" value="$value"></div>"""

    private fun comments(n: Int, type: String) = (1..n).joinToString("") { k ->
        val by = people[k * 7]
        """<div class="comment_card" data-type="$type" data-id="$type$k" data-user-uid="${by.uid}"><div class="cc_avatar" style="background-image:url(${picture("avatar", by.i * 10, "medium")})"></div>
            <span class="stars"><span class="bar" style="width:${40 + k * 20 % 61}%"></span></span><span class="pseudo">${by.name}</span><span class="age">${by.age}</span>
            <div class="cc_message">${bios[k % 4]}</div><div class="cc_date">${k * 3} ${if (k % 2 == 0) "hours" else "days"} ago</div></div>"""
    }

    private fun reply(path: String, action: String, fields: Map<String, List<String>>, field: (String) -> String): JSONObject = when {
        path.endsWith("users/login") -> obj().also { signedIn = true }
        !signedIn -> obj("error" to 1)
        path.endsWith("users/update_status") -> arrive().run { obj("user_uid" to ME, "dispo_now" to 0, "visits_notify" to 4,
            "conversations" to list(unread.map { (c, n) -> obj("uid" to c, "other_user_uid" to "u" + c.drop(1), "notifications" to n, "lastMessage_date" to lastDate(c)) })) }
        path.endsWith("search/users") -> obj("lat" to "${here.first}", "lng" to "${here.second}", "has_boosted" to if (field("keyword") + field("pseudo") == "") 2 else 0, "uids" to list(people.filter { p ->
            (field("keyword").isEmpty() || field("keyword") in p.bio) && field("pseudo").lowercase() in p.name.lowercase() && (field("online") != "1" || p.state == "online")
        }.map { it.uid }.let { if (field("keyword") + field("pseudo") != "") it else listOf(ME, "u$BOOSTED", JSONObject.NULL) + (it - ME - "u$BOOSTED") }))
        path.endsWith("users/update_geoloc") -> obj("displayCity" to "Dresden").also { here = field("lat").toDouble() to field("lng").toDouble() }
        path.endsWith("search/ucards") -> obj("h" to fields["uids"].orEmpty().joinToString("") { person(it).card("u_card") })
        path.endsWith("map/user_infos") -> obj("card" to person(field("uid")).card("map_card"))
        path.endsWith("map/bound_users") -> obj("users_list" to list(people.filter { p ->
            p.lat in field("south_lat").toDouble()..field("north_lat").toDouble() && p.lng in field("south_lng").toDouble()..field("north_lng").toDouble() &&
                p.age in field("minAge").toInt()..field("maxAge").toInt() && (field("online") != "1" || p.state == "online") && (field("online") != "4" || "is_new" in p.marks)
        }.map {
            obj("uid" to it.uid, "icon" to if (it.i == 0) "selfIcon" else if (it.i == BOOSTED) "boostedIcon" else if (it.state == "online") "onlineIcon" else if (it.state.isEmpty()) "offlineIcon" else "offline24Icon", "lat" to it.lat, "lng" to it.lng, "avatar" to picture("avatar", it.i * 10, "medium"))
        }))
        path.endsWith("get_photos_list") -> person(field("user_uid")).run {
            obj("list" to list((0 until photos).map {
                if (it == 2) obj("uid" to "v$it", "type" to "video", "path" to picture("video-thumb", i * 10 + it, "croped_thumb"))
                else obj("uid" to if (it == 0) "profile" else "ph$it", "type" to "image", "path" to if (it == 0) picture("avatar", i * 10, "medium") else picture("public-photo", i * 10 + it, "croped_thumb"))
            }))
        }
        path.endsWith("chat/get_conversations") -> obj("conversations" to list(((1..40) + opened).filter { field("keyword") in people[it].name }.map { i ->
            val p = people[i]
            obj("uid" to "c$i", "other_user_uid" to p.uid, "lastMessageUid" to if (i > 40 && "c$i" !in sent) "" else "m$i-${sent["c$i"]?.size ?: 0}", "lastMessageSenderUid" to if (mine("c$i")) ME else p.uid, "lastMessageDate" to lastDate("c$i"),
                "notifications" to (unread["c$i"] ?: 0), "is_online" to if (p.state == "online") 1 else 0, "last_connection" to lastSeen("c$i"), "is_boosted" to if (i == BOOSTED) 1 else 0, "is_moderator" to if (i == MODERATOR) 1 else 0)
        }))
        path.endsWith("get_conversations_cards") -> obj("cards" to list(fields["uids"].orEmpty().filterIndexed { n, _ -> fields["messages_uids"].orEmpty()[n].isNotEmpty() }.map { c -> obj("uid" to c, "html" to chatCard(c)) }))
        path.endsWith("get_conversations_card") -> field("uid").ifEmpty { "c" + field("user_uid").drop(1) }.let { c ->
            obj("conv_uid" to c, "card_html" to if (c.drop(1).toInt() in 1..40 || c in sent) chatCard(c) else "")
        }
        path.endsWith("load_base_messages") -> field("uid").let { c ->
            unread.remove(c)
            obj("haveMoreMessage" to if (c == "c1") 1 else 0, "other_user_status" to "24h_online", "messages_list" to list(messages(c)))
        }
        path.endsWith("load_new_messages") -> obj("messages_list" to list(messages(field("uid")).filter { it.getLong("id") > field("last_message_id").toLong() }))
        // One chat goes further back: two pages, photos in the older one only.
        path.endsWith("load_previous_messages") -> (field("last_message_id").toInt() - 1000).let { from ->
            obj("haveMoreMessage" to if (from > -40) 1 else 0, "messages_list" to list((from - 40 until from).filter { it >= -80 }.map { message(1, it, lines[(it + 80) % lines.size], it % 3 == 0, start - (14 - it) * 9_000_000L) }))
        }
        path.endsWith("send_message") -> obj().also {
            add(field("uid"), field("message"))
            // The other member starts to write.
            (context.applicationContext as App).site.socket.events.tryEmit(ChatEvent(Event.WRITING, "u" + field("uid").drop(1)))
        }
        path.endsWith("notify/get_list") -> obj("items_list" to list((1..35).map { "$it" }))
        path.endsWith("notify/get_cards") -> obj("html" to fields["ids"].orEmpty().joinToString("") { listed(it.toInt(), "${it.toInt() * 2} ${if (it.toInt() < 4) "minutes" else "hours"} ago") })
        path.endsWith("videos/search") -> obj("videos_list" to list((1..48).map { "v$it" }.filter { field("visited") !in setOf("visited", "not_visited") || (it in watched) == (field("visited") == "visited") }))
        path.endsWith("videos/record_time") -> obj().also { watched += field("uid") }
        path.endsWith("videos/get_cards") -> obj("cards" to list(fields["uids"].orEmpty().map { v ->
            val n = v.drop(1).toInt()
            val p = people[n]
            obj("uid" to v, "html" to """<div class="uv_card" data-user-uid="${p.uid}"><div class="thumbsCtn" style="background-image:url(${picture("video-thumb", n, "medium")})"></div><span class="stars"><span class="bar" style="width:${n * 20 % 101}%"></span></span>
                <span class="uv_title">${listOf("Sunrise over the river", "Bread, step by step", "", "A very long train ride through the mountains and back")[n % 4]}</span><span class="duration">00:0${n % 9 + 1}</span>
                <div class="uc_user"><span class="pseudo">${p.name}</span><span class="age">${p.age}</span></div><span class="uv_details">$n grades • ${n * 37} views • $n days ago</span></div>""")
        }))
        path.endsWith("videos/get_comments") -> obj("html_note" to """<span class="uv_details">12 grades • 444 views • 3 days ago</span>""", "titleV5" to "6 comments", "html_comments" to comments(6, "video_comment"))
        path.endsWith("get_html_player") -> obj("html" to """<video><source src="$HOST/clip.mp4"></video>""")
        action == "v5_favoritesDisplay_getList" -> obj("resultList" to if (field("type") == "favoris") people.filter { it.favorite }.joinToString(",") { it.uid } else "u5,u8,u13")
        action == "v5_favoritesDisplay_cards" -> obj("html" to fields["uids"].orEmpty().joinToString("") { listed(person(it).i, "") })
        action == "send_favorite" -> person(field("to_uid")).run { favorite = !favorite; obj("status" to 1, "is_favorite" to if (favorite) 1 else 0) }
        path.endsWith("send_medias") -> obj().also { add(field("uid"), PHOTO) }
        action == "v5_addAlbumsData" -> obj().also { if (field("type") == "private") hidden++ else shown++ }
        action == "setDiscretMode" -> JSONObject().also {
            discreetTo = field("dstatus") == "1"
            discreetAt = System.currentTimeMillis()
        }
        action == "v5_getAlbumsDatas" -> obj("avatar_uid" to "a1", "photos_public" to list((1..shown).map { obj("uid" to "a$it", "type" to "image", "thumbnail" to picture("public-photo", it, "croped_thumb")) }),
            "photos_private" to list((1..hidden).map { obj("uid" to "b$it", "type" to "image", "thumbnail" to picture("private-photo", 40 + it, "croped_thumb")) }))
        action == "switch_hideAge" -> obj("show_age" to 1)
        else -> obj("displayCity" to "Dresden", "city" to "Dresden")
    }

    private fun listed(i: Int, ago: String) = person("u$i").run {
        """<div class="notify_card $state ${if (i < 5) "unread" else ""}" data-id="$i" data-user-uid="$uid"><div class="ac_avatar" style="background-image:url(${picture("avatar", i * 10, "medium")})"></div>
            <div class="uc_name"><span class="pseudo">$name</span><span class="age">$age</span></div><span class="uc_city">$city</span><span class="ac_published_date">$ago</span></div>"""
    }

    private fun messages(c: String): List<JSONObject> {
        val i = c.drop(1).toInt()
        val old = if (i > 40) 0 else 14
        val all = List(old) { lines[(i + it) % lines.size] } + sent[c].orEmpty()
        return all.mapIndexed { at, text ->
            val n = at + 14 - old
            val mine = if (n >= 14) !text.startsWith(THEIRS) else n % 3 == 1 && !(i == 6 && n == 13)
            message(i, n, if (i == 6 && n == 13) WEBCAM_REQUEST else text.removePrefix(THEIRS), mine, if (n < 14) start - (14 - n) * 9_000_000L else times[c]!![n - 14])
        }
    }

    private fun message(i: Int, n: Int, text: String, mine: Boolean, at: Long): JSONObject {
        val kind = when (n) { 2 -> if (i % 2 == 0) "shortVideo" else "short"; 3, 5, 11 -> "photo"; 6 -> "video"; else -> if (text == PHOTO || n < -40 && n % 5 == 0) "photo" else null }
        return obj("id" to i * 1000L + n, "post_id" to "c$i-$n", "user_uid" to if (mine) ME else "u$i", "date" to date(at), "message" to if (kind != null) "[$kind:x|f$n]" else text,
            "type" to if (n in 9..10 || n == 12) "flash" else "text", "deleted" to if (n == 9) 1 else 0, "read" to if (n < 12) 1 else 0, "read_date" to date(start - (13 - n) * 9_000_000L), "is_live" to if (n == 5) 1 else 0,
            "photo_url" to if (kind != null) picture("chat-photo", photoOf("c$i-$n"), "thumb") else "", "suspicious" to if (i == 6 && n == 8) 1 else 0)
    }

    private fun photoOf(postId: String) = postId.hashCode() and 0xFFFF

    private fun smiley(): ByteArray {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 7f }
        Canvas(b).apply { drawCircle(48f, 48f, 42f, p); drawArc(26f, 30f, 70f, 72f, 20f, 140f, false, p); drawCircle(34f, 36f, 3f, p); drawCircle(62f, 36f, 3f, p) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** A landscape from the picture's number: sky, sun, hills; tall, wide or square as the site's files are. */
    private fun draw(path: String): ByteArray {
        val seed = Regex("/p(\\d+)/").find(path)!!.groupValues[1].toInt()
        val file = path.substringAfterLast('/')
        val r = Random(seed)
        val square = "avatar" in path || file == "croped_thumb.webp"
        val (ratioW, ratioH) = if ("video-thumb" in path) 9 to 16 else if (square) 1 to 1 else listOf(3 to 4, 4 to 3, 1 to 1)[seed % 3]
        val long = if (file == "large.webp") 1200 else if (file == "censored.webp") 12 else 400
        val w = long * ratioW / maxOf(ratioW, ratioH)
        val h = long * ratioH / maxOf(ratioW, ratioH)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val hue = r.nextInt(360).toFloat()
        fun tone(shift: Int, s: Float, v: Float) = Color.HSVToColor(floatArrayOf((hue + shift) % 360, s, v))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), tone(0, 0.45f, 0.95f), tone(40, 0.25f, 1f), Shader.TileMode.CLAMP)
        c.drawPaint(p)
        p.shader = null
        p.color = Color.WHITE
        c.drawCircle(w * (0.2f + r.nextFloat() * 0.6f), h * 0.28f, minOf(w, h) * 0.09f, p)
        for (k in 0..2) {
            p.color = tone(120 + k * 15, 0.45f, 0.75f - k * 0.18f)
            val y = h * (0.5f + k * 0.15f)
            c.drawPath(Path().apply {
                moveTo(0f, y + h * 0.05f)
                cubicTo(w * 0.25f, y - h * 0.18f * r.nextFloat(), w * 0.6f, y + h * 0.12f, w.toFloat(), y - h * 0.08f * r.nextFloat())
                lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close()
            }, p)
        }
        p.color = Color.WHITE
        p.textSize = minOf(w, h) * 0.12f
        c.drawText("$seed", w * 0.06f, h * 0.94f, p)
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
