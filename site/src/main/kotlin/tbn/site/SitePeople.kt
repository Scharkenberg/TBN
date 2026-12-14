package tbn.site

import org.jsoup.Jsoup
import tbn.core.ListKind
import tbn.core.Listed
import tbn.core.People
import tbn.core.Presence

class SitePeople(private val s: Session) : People {
    private fun ListKind.type() = when (this) {
        ListKind.Visits -> "visits"
        ListKind.Favorites, ListKind.FavoriteOf -> "favoris"
        ListKind.Blocked -> "blacklist"
    }

    private fun ListKind.filter() = if (this == ListKind.FavoriteOf) "from" else "to"

    override suspend fun ids(kind: ListKind): List<String> =
        if (kind == ListKind.Visits) s.decode(s.post("api/notify/get_list", "action" to "notify_get_list", "type" to "visits", "only_online" to 0).getValue("items_list"))
        else s.post("actions.php", "action" to "v5_favoritesDisplay_getList", "type" to kind.type(), "filter" to kind.filter(), "keyword" to "")
            .str("resultList").split(',').filter { it.isNotEmpty() }

    override suspend fun cards(kind: ListKind, ids: List<String>): List<Listed> {
        val html = if (kind == ListKind.Visits) s.post("api/notify/get_cards", "action" to "notify_get_cards", "type" to "visits", "ids" to ids).str("html")
        else s.post("actions.php", "action" to "v5_favoritesDisplay_cards", "type" to kind.type(), "filter" to kind.filter(), "uids" to ids).str("html")
        return Jsoup.parseBodyFragment(html).select(".notify_card").map { e ->
            Listed(
                id = e.attr("data-id"),
                uid = e.attr("data-user-uid"),
                name = e.select(".uc_name .pseudo").text(),
                age = e.select(".uc_name .age").text(),
                avatar = backgroundUrl(e.select(".ac_avatar").attr("style")),
                city = e.select(".uc_city").text(),
                presence = when {
                    e.hasClass("online") -> Presence.Online
                    e.hasClass("last24h") -> Presence.Recent
                    else -> Presence.Offline
                },
                ago = e.select(".ac_published_date").text(),
                unread = e.hasClass("unread"),
            )
        }
    }

    override suspend fun remove(kind: ListKind, item: Listed) {
        when (kind) {
            ListKind.Visits -> s.post("actions.php", "action" to "notify_remove_item", "type" to "visits", "id" to item.id)
            ListKind.Favorites -> s.post("actions.php", "action" to "send_favorite", "to_uid" to item.uid)
            ListKind.FavoriteOf -> error("not removable")
            ListKind.Blocked -> s.post("actions.php", "action" to "user_deblacklist", "uid" to item.uid)
        }
    }

    override suspend fun readAllVisits() {
        s.post("actions.php", "action" to "notify_read_all", "type" to "visits")
    }
}
