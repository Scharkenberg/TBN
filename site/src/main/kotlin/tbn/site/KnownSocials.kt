package tbn.site

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import org.jsoup.nodes.Element
import tbn.core.Social

/**
 * Members' linked accounts, kept from the profiles opened: the site tells them on the profile page only, and a card must not
 * fetch that page (it may count as a visit).
 */
internal object KnownSocials {
    lateinit var file: File

    private val known by lazy {
        ConcurrentHashMap<String, List<Social>>().also { all ->
            if (file.exists()) file.readLines().map { it.split('\t') }.filter { it.size == 4 }
                .groupBy({ it[0] }) { (_, network, name, url) -> Social(Social.Network.valueOf(network), name, url) }.let(all::putAll)
        }
    }

    fun of(uid: String): List<Social> = known[uid].orEmpty()

    @Synchronized
    fun keep(uid: String, socials: List<Social>) {
        if (socials == of(uid)) return
        if (socials.isEmpty()) known.remove(uid) else known[uid] = socials
        file.writeText(known.entries.joinToString("\n") { (u, l) -> l.joinToString("\n") { "$u\t${it.network.name}\t${it.name}\t${it.url}" } })
    }

    fun reset() {
        known.clear()
        file.delete()
    }
}

private val networks = mapOf(
    "uc_twitter_name" to Social.Network.X, "uc_instagram_name" to Social.Network.Instagram, "uc_snapchat_name" to Social.Network.Snapchat,
)

internal fun parseSocials(profile: Element): List<Social> = profile.select(".uc_sns a[href^=https://]").mapNotNull { a ->
    networks[a.className()]?.let { Social(it, a.text(), a.attr("href")) }
}
