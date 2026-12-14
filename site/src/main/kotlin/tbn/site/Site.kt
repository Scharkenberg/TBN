package tbn.site

import tbn.core.Account
import java.io.File

class Site(dir: File) : Account {
    val session = Session(File(dir, "cookies.txt"))
    val socket = Socket(session)
    val members = SiteMembers(session)
    val chat = SiteChat(session, socket)
    val map = SiteMap(session)
    val videos = SiteVideos(session, socket)
    val profiles = SiteProfiles(session)
    val people = SitePeople(session)

    override suspend fun resume(): Boolean {
        session.refreshTokens()
        session.myUid = session.post("api/users/update_status", "action" to "u_up3", "date" to 0, "first" to true, "user_uid" to "", "get_al" to "", "inactif" to 0)
            .str("user_uid")
        return session.myUid.isNotEmpty()
    }

    override suspend fun login(email: String, password: String) {
        session.login(email, password)
        check(resume())
    }
}
