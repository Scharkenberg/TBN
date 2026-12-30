package tbn.site

import org.jsoup.Jsoup
import tbn.core.Event
import tbn.core.ListKind
import tbn.core.Listed
import tbn.core.People

class SitePeople(private val s: Session, private val socket: Socket, private val moments: Moments) : People {
    override val shown = HashMap<ListKind, List<Listed>>()

    override suspend fun ids(kind: ListKind): List<String> = when (kind) {
        ListKind.Visits -> s.post("api/notify/get_list", "action" to "notify_get_list", "type" to "visits", "only_online" to 0).getValue("items_list").decode()
        ListKind.Blocked -> s.listIds("blacklist", "to", "")
    }

    override suspend fun cards(kind: ListKind, ids: List<String>): List<Listed> {
        val html = when (kind) {
            ListKind.Visits -> s.post("api/notify/get_cards", "action" to "notify_get_cards", "type" to "visits", "ids" to ids).str("html")
            ListKind.Blocked -> s.post("actions.php", "action" to "v5_favoritesDisplay_cards", "type" to "blacklist", "filter" to "to", "uids" to ids).str("html")
        }
        return moments.read { at -> Jsoup.parseBodyFragment(html).select(".notify_card").map { e ->
            Listed(
                id = e.attr("data-id"),
                uid = e.attr("data-user-uid"),
                name = e.select(".uc_name .pseudo").label(),
                age = e.select(".uc_name .age").text(),
                avatar = backgroundUrl(e.select(".ac_avatar").attr("style")),
                city = e.select(".uc_city").text(),
                presence = e.presence(),
                at = at("visit" + e.attr("data-id"), e.select(".ac_published_date").text()),
                unread = e.hasClass("unread"),
            )
        } }
    }

    override suspend fun remove(kind: ListKind, item: Listed) {
        when (kind) {
            ListKind.Visits -> s.post("actions.php", "action" to "notify_remove_item", "type" to "visits", "id" to item.id)
            ListKind.Blocked -> s.post("actions.php", "action" to "user_deblacklist", "uid" to item.uid)
        }.done()
        if (kind == ListKind.Blocked) socket.notify(item.uid, Event.UNBLOCKED)
    }

    override suspend fun markSeen(kind: ListKind) {
        if (kind == ListKind.Visits) s.post("actions.php", "action" to "notify_read_all", "type" to "visits").done()
    }
}