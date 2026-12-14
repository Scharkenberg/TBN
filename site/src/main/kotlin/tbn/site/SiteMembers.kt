package tbn.site

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import tbn.core.Member
import tbn.core.MemberFilter
import tbn.core.Members
import tbn.core.Photo
import tbn.core.Presence

class SiteMembers(private val s: Session) : Members {
    @Serializable
    private class SearchResult(val uids: List<String>, val has_boosted: Int)

    private var last = SearchResult(emptyList(), 0)

    override suspend fun search(filter: MemberFilter): List<String> {
        last = s.decode(
            s.post(
                "api/search/users",
                "action" to "user_search4", "minAge" to filter.minAge, "maxAge" to filter.maxAge, "city" to "", "country" to "",
                "city_search" to "", "postcode" to "", "pumping" to filter.pumping, "mobility" to filter.mobility, "keyword" to filter.keyword,
                "pseudo" to "", "online" to if (filter.onlineOnly) 2 else 0, "trips" to "", "count" to 1, "display" to "mosaic",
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
        return Jsoup.parseBodyFragment(r.str("h")).select(".u_card[data-user-uid]").map(::parseMember)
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
)
