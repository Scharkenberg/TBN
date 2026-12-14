package tbn.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.Members
import tbn.core.Photo
import tbn.core.Presence

class SiteMembers(private val s: Session, private val cache: java.io.File? = null) : Members {
    private var defaultSearch = true

    override suspend fun cached(): List<Member> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (cache?.exists() != true) emptyList() else Jsoup.parseBodyFragment(cache.readText()).select(".u_card[data-user-uid]").map(::parseMember)
    }

    @Serializable
    private class SearchResult(val uids: List<String>, val has_boosted: Int)

    private var last = SearchResult(emptyList(), 0)

    override suspend fun search(filter: MemberFilter): List<String> {
        // Favourites mode as the site's favourites list: ids from v5_favoritesDisplay_getList (to = mine, from = of me), cards as usual.
        if (filter.mode == tbn.core.MemberMode.Favorites) {
            defaultSearch = false
            val ids = s.post("actions.php", "action" to "v5_favoritesDisplay_getList", "type" to "favoris", "filter" to if (filter.favoritesOf) "from" else "to", "keyword" to filter.keyword)
                .str("resultList").split(',').filter { it.isNotEmpty() }
            last = SearchResult(ids, 0)
            return ids
        }
        defaultSearch = filter == MemberFilter()
        last = s.decode(
            s.post(
                "api/search/users",
                "action" to "user_search4", "minAge" to filter.minAge, "maxAge" to filter.maxAge, "city" to filter.city, "country" to filter.country,
                "city_search" to filter.city, "postcode" to "",
                "pumping" to if (filter.pumping.size in 1..2) filter.pumping.sorted().joinToString("/") else "",
                "mobility" to (filter.mobility.singleOrNull() ?: "both"), "keyword" to filter.keyword,
                "pseudo" to filter.username, "online" to filter.mode.value, "trips" to "", "count" to 1, "display" to "mosaic",
            )
        )
        return last.uids
    }

    override suspend fun cards(uids: List<String>): List<Member> {
        val r = s.post(
            "api/search/ucards",
            "action" to "user_search4_get_cards", "currentIndex" to last.uids.indexOf(uids.first()),
            "uids" to uids, "has_boosted" to last.has_boosted, "first_uid" to last.uids.getOrElse(1) { "" },
        )
        val html = r.str("h")
        if (defaultSearch && uids.first() == last.uids.firstOrNull()) cache?.writeText(html)
        return Jsoup.parseBodyFragment(html).select(".u_card[data-user-uid]").map(::parseMember)
    }

    override suspend fun photos(uid: String): List<Photo> = memberPhotos(s, uid)
}

fun backgroundUrl(style: String) = Regex("url\\(\"?([^\")]+)").find(style)!!.groupValues[1]

fun parseMember(e: Element) = Member(
    uid = e.attr("data-user-uid"),
    name = e.selectFirst(".uc_name")!!.select(".pseudo").text(),
    age = e.selectFirst(".uc_name")!!.select(".age").text(),
    city = e.select(".uc_loc .uc_city").text(),
    avatar = e.select(".uc_avatar img").attr("src").ifEmpty { backgroundUrl(e.select(".ac_avatar").attr("style")) },
    photos = e.select(".uc_nbPhotos").text().toIntOrNull() ?: 0,
    presence = when {
        e.hasClass("online") -> Presence.Online
        e.hasClass("last24h") -> Presence.Recent
        else -> Presence.Offline
    },
    premium = e.hasClass("is_premium") || e.hasClass("true_premium"),
    certified = e.hasClass("is_certified"),
    favorite = e.hasClass("is_favorite"),
    pumping = e.select(".uc_pref.pumping").text(),
    mobility = e.select(".uc_pref.mobility").text(),
    presentation = e.select(".uc_presentation .pTxt").text(),
    lastSeen = e.select(".last_connection_date").text(),
    availableNow = e.hasClass("dispo_now"),
    isNew = e.hasClass("is_new"),
)
