#if targetEnvironment(simulator)
import CoreGraphics
import Foundation
import ImageIO
import Synchronization
import UIKit

/// The site with made-up people, for the simulator only: started with `-demo yes`, the app answers all its requests here, in the site's own
/// formats, and none goes out. `-demo login` starts signed out. The Android app's demo, in short.
final class Demo: URLProtocol {
    static let mode = UserDefaults.standard.string(forKey: "demo")
    private static let world = Mutex(World())

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let url = request.url!
        let path = url.path
        // The clip, saved: slowly, for its progress to be seen.
        if url.isFileURL {
            let clip = try! Data(contentsOf: url)
            client?.urlProtocol(self, didReceive: URLResponse(url: url, mimeType: "video/mp4", expectedContentLength: clip.count, textEncodingName: nil), cacheStoragePolicy: .notAllowed)
            for start in stride(from: 0, to: clip.count, by: clip.count / 10) {
                Thread.sleep(forTimeInterval: 0.4)
                client?.urlProtocol(self, didLoad: clip.dropFirst(start).prefix(clip.count / 10))
            }
            client?.urlProtocolDidFinishLoading(self)
            return
        }
        let (type, body): (String, Data)
        if path.contains("/gphoto/") {
            (type, body) = ("image/jpeg", landscape(path))
        } else if path.contains("/smiley/") {
            (type, body) = ("image/png", smiley())
        } else if request.httpMethod == "POST" {
            let form = Form(request.httpBodyStream.map(read) ?? "")
            let results = Self.world.withLock { $0.reply(path, form) }
            (type, body) = ("application/json", Data("{\"results\":\(results)}".utf8))
        } else {
            let query = URLComponents(url: url, resolvingAgainstBaseURL: true)?.queryItems ?? []
            let asked = Dictionary(query.map { ($0.name, $0.value ?? "") }) { a, _ in a }
            (type, body) = ("text/html", Data(Self.world.withLock { $0.page(path, asked) }.utf8))
        }
        let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": type])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: body)
        client?.urlProtocolDidFinishLoading(self)
    }

    private func read(_ stream: InputStream) -> String {
        stream.open()
        defer { stream.close() }
        var all = Data()
        var part = [UInt8](repeating: 0, count: 1 << 14)
        while case let n = stream.read(&part, maxLength: part.count), n > 0 { all += part[..<n] }
        return String(decoding: all, as: UTF8.self)
    }
}

private struct Form {
    private var values: [String: [String]] = [:]

    init(_ body: String) {
        for pair in body.split(separator: "&") {
            let parts = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false).map { String($0).removingPercentEncoding ?? "" }
            values[parts[0].before("[]"), default: []].append(parts.last ?? "")
        }
    }

    func all(_ name: String) -> [String] { values[name] ?? [] }
    subscript(_ name: String) -> String { values[name]?.first ?? "" }
}

/// The same numbers at every start.
private struct Dice: RandomNumberGenerator {
    var state: UInt64

    init(_ seed: Int) { state = UInt64(seed) &* 0x9E37_79B9_7F4A_7C15 }

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

private let me = "u0"
private let boosted = 9
private let moderator = 12
private let home = (lat: 51.05, lng: 13.74)
private let names = [
    "Demo", "Anna", "Ben", "Clara", "David", "Emil", "Frieda", "Gustav", "Hanna", "Ida", "Jonas", "Karl", "Lena", "Mika", "Nora", "Oskar", "Paula",
    "Quentin", "Rosa", "Samuel", "Tilda", "Ulrich", "Vera", "Wilma", "Xaver", "Yara", "Zeno", "Maximilian-Alexander", "Bo", "Christina_from_the_hills",
]
private let cities = ["Dresden", "Pirna", "Meissen", "Radebeul", "Freital", "Brandenburg an der Havel", "Leipzig"]
private let bios = [
    "Out in the hills most weekends. Tell me your favourite trail! #hiking #coffee",
    "Baking bread, growing tomatoes and always looking for a good book. #baking #books",
    "Photographer of clouds.",
    "New in town and curious about the river path, the old quarter and the best place for cake. I like board games, long train rides, quiet museums and loud concerts. #boardgames #trains #museums",
    "",
]
private let lines = [
    "Hello!", "Have you been up the hill this week?", "The view was lovely, a bit foggy in the morning though.", "Shall we take the 9:15 train?",
    "Yes, see you at platform 3", "I will bring sandwiches and the map. The path along the river is closed, so we go over the meadow and through the wood.", "Great 👍", "[e:3]",
]
private let titles = ["Sunrise over the river", "Bread, step by step", "", "A very long train ride through the mountains and back"]

private struct Person {
    let i: Int
    let uid, name, city, state, seen, marks, bio: String
    let age, photos: Int
    let lat, lng: Double
    var favorite: Bool

    init(_ i: Int) {
        var r = Dice(i + 7)
        self.i = i
        uid = "u\(i)"
        name = names[i % names.count] + (i < names.count ? "" : "\(i / names.count + 1)")
        age = .random(in: 20..<70, using: &r)
        city = cities.randomElement(using: &r)!
        // Two live at one address.
        let (up, right) = (Double.random(in: -0.06...0.06, using: &r), Double.random(in: -0.1...0.1, using: &r))
        (lat, lng) = (6...7).contains(i) ? (home.lat + 0.012, home.lng + 0.02) : (home.lat + up, home.lng + right)
        state = i == 0 ? "online" : ["online", "last24h", "last24h", ""].randomElement(using: &r)!
        switch state {
        case "online": seen = "currently online"
        case "last24h": seen = "online \(Int.random(in: 1...20, using: &r)) hours ago"
        default: seen = "online \(Int.random(in: 2...10, using: &r)) days ago"
        }
        var marks: [String] = []
        for mark in ["is_premium", "is_certified", "is_new", "dispo_now"] where Int.random(in: 0..<4, using: &r) == 0 { marks.append(mark) }
        if i == boosted { marks.append("is_boosted") }
        if i == moderator { marks.append("is_moderator") }
        self.marks = marks.joined(separator: " ")
        bio = bios.randomElement(using: &r)!
        photos = .random(in: 1...8, using: &r)
        favorite = Int.random(in: 0..<5, using: &r) == 0
    }
}

private struct World {
    private var people = (0..<90).map(Person.init)
    private let start = now
    private var signedIn = Demo.mode != "login"
    /// Names censored files while on.
    private var discreet = false
    /// Messages since the start, by chat.
    private var added: [String: [(text: String, own: Bool, at: Int)]] = [:]
    /// Chats opened with members beyond the first 40: listed without a message until one is sent.
    private var opened: Set<Int> = []
    private var graded: [String: Int] = [:]
    private var unread = Dictionary(uniqueKeysWithValues: (1...40).filter { $0 % 3 == 0 }.map { ("c\($0)", $0 % 5 + 1) })

    private func picture(_ kind: String, _ n: Int, _ file: String) -> String { "\(site)/gphoto/\(kind)/p\(n)/\(discreet ? "censored" : file).webp?ts=1&sig=demo" }
    private func index(_ id: String) -> Int { Int(id.dropFirst()) ?? 0 }
    private func person(_ uid: String) -> Person { people[min(max(index(uid), 0), people.count - 1)] }

    /// As the site writes dates: Paris time.
    private func date(_ ms: Int) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "Europe/Paris")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    private func own(_ c: String) -> Bool { added[c]?.last?.own ?? (index(c) % 3 == 1) }
    private func lastDate(_ c: String) -> String { date(added[c]?.last?.at ?? start - index(c) * index(c) * 1_900_000) }
    private func lastSeen(_ c: String) -> String { date(start - index(c) * 2_700_000) }

    // MARK: Markup

    private func card(_ p: Person, _ kind: String, _ more: String = "") -> String {
        """
        <div class="\(kind) \(p.state) \(p.marks) \(p.favorite ? "is_favorite" : "") \(p.i == 0 ? "self" : "")" data-user-uid="\(p.uid)">
        <div class="uc_name"><span class="pseudo">\(p.name)</span> <span class="age">\(p.age)</span></div><div class="uc_loc"><span class="uc_city">\(p.city)</span></div>
        <div class="uc_avatar"><img src="\(picture("avatar", p.i * 10, "medium"))"></div><span class="uc_pref pumping">Hiker</span><span class="uc_pref mobility">by train</span>
        <span class="uc_pref serologie">Level: beginner</span><div class="uc_presentation"><span class="pTxt">\(p.bio)</span></div><div class="last_connection_date">\(p.seen)</div>\(more)</div>
        """
    }

    private func chatCard(_ c: String) -> String {
        let p = person(c)
        let own = own(c)
        let receipt = own ? "<span class=\"dic_read_infos \(added[c] != nil || p.i % 2 == 0 ? "not_read" : "")\"></span>" : ""
        let new = unread[c].map { "<div class=\"dic_notifs\">\($0)</div>" } ?? ""
        return """
        <div class="di_card \(p.state) \(p.favorite ? "is_favorite" : "") \(own ? "self" : "")" data-uid="\(c)" data-user-uid="\(p.uid)" data-lastMessageDate="\(lastDate(c))" data-lastConnection="\(lastSeen(c))">
        \(new)<div class="dic_avatar" style="background-image:url(\(picture("avatar", p.i * 10, "medium")))"></div>
        <span class="pseudo">\(p.name)</span><span class="age">\(p.age)</span><div class="dic_message">\(receipt)\(added[c]?.last?.text ?? lines[(p.i + 7) % 7])</div></div>
        """
    }

    private func listed(_ i: Int, _ ago: String) -> String {
        let p = people[i]
        return """
        <div class="notify_card \(p.state) \(i < 5 ? "unread" : "")" data-id="\(i)" data-user-uid="\(p.uid)"><div class="ac_avatar" style="background-image:url(\(picture("avatar", i * 10, "medium")))"></div>
        <div class="uc_name"><span class="pseudo">\(p.name)</span><span class="age">\(p.age)</span></div><span class="uc_city">\(p.city)</span><span class="ac_published_date">\(ago)</span></div>
        """
    }

    private func comments(_ n: Int, _ type: String) -> String {
        (0..<n).map { k in
            let by = people[(k + 1) * 7]
            return """
            <div class="comment_card" data-type="\(type)" data-id="\(type)\(k)" data-user-uid="\(by.uid)"><div class="cc_avatar" style="background-image:url(\(picture("avatar", by.i * 10, "medium")))"></div>
            <span class="stars"><span class="bar" style="width:\(40 + k * 20 % 61)%"></span></span><span class="pseudo">\(by.name)</span><span class="age">\(by.age)</span>
            <div class="cc_message">\(bios[k % 4])</div><div class="cc_date">\((k + 1) * 3) \(k % 2 == 0 ? "hours" : "days") ago</div></div>
            """
        }.joined()
    }

    private func video(_ uid: String) -> String {
        let n = index(uid)
        let p = people[n]
        return """
        <div class="uv_card" data-user-uid="\(p.uid)"><div class="thumbsCtn" style="background-image:url(\(picture("video-thumb", n, "medium")))"></div><span class="stars"><span class="bar" style="width:\(n * 20 % 101)%"></span></span>
        <span class="uv_title">\(titles[n % 4])</span><span class="duration">00:0\(n % 9 + 1)</span>
        <div class="uc_user"><span class="pseudo">\(p.name)</span><span class="age">\(p.age)</span></div><span class="uv_details">\(n) grades • \(n * 37) views • \(n) days ago</span></div>
        """
    }

    private func line(_ label: String, _ name: String, _ value: String) -> String { "<div class=\"line\"><label>\(label)</label><input type=\"text\" name=\"\(name)\" value=\"\(value)\"></div>" }

    // MARK: Pages

    mutating func page(_ path: String, _ q: [String: String]) -> String {
        let uid = q["uid"] ?? q["vars", default: ""].after("|")
        switch path.afterLast("/") {
        case "disconnect":
            signedIn = false
            return ""
        case "runtime_tokens": return #"{"csrf_token":"demodemodemo","login_sig":"demo"}"#
        case "edit-profile":
            return """
            <body class="user_is_premium"><form id="inscription_form">\(line("Username", "pseudo", "Demo"))\(line("Email", "email", "demo@example.org"))
            <div class="line"><label>About you</label><textarea name="presentation">\(bios[0])</textarea></div><div class="line birthyear show_age"><label>Age</label><input type="text" name="age" value="30"></div>
            \(line("City", "city", "Dresden"))<div class="line"><label>I am</label><select name="pumping"><option value="a" selected>Hiker</option><option value="b">Cyclist</option></select></div></form>
            """
        case "reglages":
            return """
            <body class="user_is_premium \(discreet ? "discretMode" : "")">
            <form id="reglages_form"><div class="line"><label>Sound in chats</label><select name="chat_sound"><option value="1" selected>On</option><option value="0">Off</option></select></div>
            <div class="line"><label>Language</label><select name="lang_id"><option value="1" selected>English</option><option value="2">German</option></select></div></form>
            """
        case "mapSelfDisplaySetting.php": return #"<div class="map_display_option real selected"></div>"#
        case "user_profil.php":
            let p = person(uid)
            let accounts = "<span class=\"uc_sns\"><a href=\"https://x.com/demo_\(p.i)\" class=\"uc_twitter_name\">demo_\(p.i)</a><a href=\"https://www.instagram.com/demo_\(p.i)/\" class=\"uc_instagram_name\">demo_\(p.i)</a></span>"
            let more = "\(p.i % 3 == 0 ? accounts : "")<div class=\"uc_comments_title\">\(p.i % 4) testimonies</div>\(comments(p.i % 4, "comment"))"
            return card(p, "u_card", more) + "<script>datas.tako = \"\(uid)\"; datas.toka = \"\(uid)\"</script>"
        case "user_galerie.php":
            if let id = q["file_id"] { return "<div data-post_id=\"\(id)\" data-filePath=\"\(picture("public-photo", photo(of: id), "large"))\"></div>" }
            let p = person(uid)
            return (0..<p.photos).map { "<div data-uid=\"\($0 == 0 ? "first" : "ph\($0)")\" data-filePath=\"\(picture("public-photo", p.i * 10 + $0, "large"))\"></div>" }.joined()
        case "chat_conversation.php":
            let i = index(uid)
            if i > 40 { opened.insert(i) }
            return "<div class=\"other_user_new\">1</div><form class=\"chat_conversation_form\" data-uid=\"c\(i)\"></form>"
        case "user_position.php": return "this.lat = \(person(uid).lat); this.lng = \(person(uid).lng);"
        case "user_video.php": return ##"<form id="user_video_popin_form"><span class="stars"><span class="bar" style="width:\##((graded[uid] ?? 0) * 20)%"></span></span></form>"##
        case "confirm_flash.php": return #"<div data-value="1">Hello there!</div><div data-value="2">Nice pictures</div><script>datas.tako = "1"; datas.toka = "1"; user_pseudo = "Demo"</script>"#
        default: return "<body>"
        }
    }

    // MARK: Answers

    /// The JSON of an answer's results.
    mutating func reply(_ path: String, _ f: Form) -> String {
        let call = path.afterLast("/")
        if call == "login" { signedIn = true }
        var r = signedIn ? call == "actions.php" ? action(f) : answer(call, f) : ["error": 1]
        r["complete"] = 1
        return String(decoding: try! JSONSerialization.data(withJSONObject: r), as: UTF8.self)
    }

    private mutating func answer(_ call: String, _ f: Form) -> [String: Any] {
        switch call {
        case "update_status":
            arrive()
            let chats: [[String: Any]] = unread.map { ["uid": $0, "other_user_uid": "u\(index($0))", "notifications": $1, "lastMessage_date": lastDate($0)] }
            return ["user_uid": me, "dispo_now": 0, "visits_notify": 4, "conversations": chats]
        case "users": return search(f)
        case "update_geoloc": return ["displayCity": "Dresden"]
        case "ucards": return ["h": f.all("uids").map { card(person($0), "u_card") }.joined()]
        case "user_infos": return ["card": card(person(f["uid"]), "map_card")]
        case "bound_users": return ["users_list": around(f)]
        case "get_photos_list":
            let p = person(f["user_uid"])
            return ["list": (0..<p.photos).map { k -> [String: Any] in
                let n = p.i * 10 + k
                if k == 2 { return ["uid": "v2", "type": "video", "path": picture("video-thumb", n, "croped_thumb")] }
                return ["uid": k == 0 ? "profile" : "ph\(k)", "type": "image", "path": k == 0 ? picture("avatar", n, "medium") : picture("public-photo", n, "croped_thumb")]
            }]
        case "get_conversations": return ["conversations": (Array(1...40) + opened.sorted()).map(head)]
        case "get_conversations_cards": return ["cards": f.all("uids").map { ["uid": $0, "html": chatCard($0)] }]
        case "get_conversations_card":
            let c = f["uid"].isEmpty ? "c\(index(f["user_uid"]))" : f["uid"]
            return ["conv_uid": c, "card_html": 1...40 ~= index(c) || added[c] != nil ? chatCard(c) : ""]
        case "load_base_messages":
            unread[f["uid"]] = nil
            return ["haveMoreMessage": f["uid"] == "c1" ? 1 : 0, "other_user_status": "24h_online", "messages_list": messages(f["uid"])]
        case "load_new_messages":
            let last = Int(f["last_message_id"]) ?? 0
            return ["messages_list": messages(f["uid"]).filter { ($0["id"] as! Int) > last }]
        case "load_previous_messages":
            // One chat goes further back: two pages, photos in the older one only.
            let from = (Int(f["last_message_id"]) ?? 0) - 1000
            return ["haveMoreMessage": from > -40 ? 1 : 0, "messages_list": (from - 40..<from).filter { $0 >= -80 }.map { n -> [String: Any] in
                var m = message(1, n, lines[(n + 80) % lines.count], n % 3 == 0, start - (14 - n) * 9_000_000)
                m["read"] = 1
                if n < -40, n % 5 == 0 { (m["message"], m["photo_url"]) = ("[photo:x|f\(n)]", picture("chat-photo", photo(of: "c1-\(n)"), "thumb")) }
                return m
            }]
        case "send_message": added[f["uid"], default: []].append((f["message"], true, now))
        case "get_list": return ["items_list": (1...35).map(String.init)]
        case "get_cards":
            if !f.all("ids").isEmpty { return ["html": f.all("ids").compactMap { Int($0) }.map { listed($0, "\($0 * 2) \($0 < 4 ? "minutes" : "hours") ago") }.joined()] }
            return ["cards": f.all("uids").map { ["uid": $0, "html": video($0)] }]
        case "search": return ["videos_list": (1...48).map { "v\($0)" }]
        case "get_comments":
            return ["html_note": #"<span class="uv_details">12 grades • 444 views • 3 days ago</span>"#, "titleV5": "6 comments", "html_comments": comments(6, "video_comment")]
        case "get_html_player":
            // The Android demo's clip, from the sources this was built from: nothing of it is in the app.
            let clip = (0..<5).reduce(URL(filePath: #filePath)) { url, _ in url.deletingLastPathComponent() }.appending(path: "Android/app/src/demo/assets/clip.mp4")
            return ["html": "<video><source src=\"\(clip.absoluteString)\"></video>"]
        default: break
        }
        return [:]
    }

    private mutating func action(_ f: Form) -> [String: Any] {
        switch f["action"] {
        case "v5_favoritesDisplay_getList": return ["resultList": f["type"] == "favoris" ? people.filter(\.favorite).map(\.uid).joined(separator: ",") : "u5,u8,u13"]
        case "v5_favoritesDisplay_cards": return ["html": f.all("uids").map { listed(index($0), "") }.joined()]
        case "send_favorite":
            let i = person(f["to_uid"]).i
            people[i].favorite.toggle()
            return ["is_favorite": people[i].favorite ? 1 : 0]
        case "setDiscretMode": discreet = f["dstatus"] == "1"
        case "v5_getAlbumsDatas":
            func items(_ kind: String, _ numbers: ClosedRange<Int>) -> [[String: Any]] { numbers.map { ["uid": "a\($0)", "type": "image", "thumbnail": picture(kind, $0, "croped_thumb")] } }
            return ["avatar_uid": "a1", "photos_public": items("public-photo", 1...11), "photos_private": items("private-photo", 41...44)]
        case "getPredefMessages": return ["messages": lines.prefix(3).enumerated().map { ["id": "\($0)", "texte": $1] }]
        case "usePredefMessage": return ["message_html": lines[Int(f["id"]) ?? 0]]
        case "switch_hideAge": return ["show_age": 1]
        case "user_videos_set_note": graded[f["uid"]] = Int(f["note"])
        default: break
        }
        return ["city": "Dresden"]
    }

    private func search(_ f: Form) -> [String: Any] {
        let (word, name) = (f["keyword"], f["pseudo"].lowercased())
        let found = people.filter { p in
            (word.isEmpty || p.bio.contains(word) || p.name.localizedStandardContains(word)) && (name.isEmpty || p.name.lowercased().contains(name)) && (f["online"] != "1" || p.state == "online")
        }.map(\.uid)
        if !word.isEmpty || !name.isEmpty { return ["lat": "", "lng": "", "has_boosted": 0, "uids": found] }
        let first: [Any] = [me, "u\(boosted)", NSNull()]
        return ["lat": "\(home.lat)", "lng": "\(home.lng)", "has_boosted": 2, "uids": first + found.filter { $0 != me && $0 != "u\(boosted)" }]
    }

    private func around(_ f: Form) -> [[String: Any]] {
        func n(_ name: String) -> Double { Double(f[name]) ?? 0 }
        let (south, north, west, east) = (n("south_lat"), n("north_lat"), n("south_lng"), n("north_lng"))
        return people.filter { p in
            p.lat >= south && p.lat <= north && p.lng >= west && p.lng <= east && (f["online"] != "1" || p.state == "online") && (f["online"] != "4" || p.marks.contains("is_new"))
        }.map { p in
            let icon = p.i == 0 ? "selfIcon" : p.i == boosted ? "boostedIcon" : p.state == "online" ? "onlineIcon" : p.state.isEmpty ? "offlineIcon" : "offline24Icon"
            return ["uid": p.uid, "icon": icon, "lat": p.lat, "lng": p.lng, "avatar": picture("avatar", p.i * 10, "medium")]
        }
    }

    // MARK: Chats

    /// One message comes after a minute, without an event: only the status tells of it.
    private mutating func arrive() {
        if added["c5"] != nil || now - start < 60_000 { return }
        added["c5"] = [("Are you coming along on Sunday?", false, now)]
        unread["c5"] = 1
    }

    private func head(_ i: Int) -> [String: Any] {
        let c = "c\(i)"
        return [
            "uid": c, "other_user_uid": "u\(i)", "lastMessageUid": i > 40 && added[c] == nil ? "" : "m\(i)-\(added[c]?.count ?? 0)", "lastMessageSenderUid": own(c) ? me : "u\(i)",
            "lastMessageDate": lastDate(c), "notifications": unread[c] ?? 0, "is_online": people[i].state == "online" ? 1 : 0, "last_connection": lastSeen(c),
            "is_boosted": i == boosted ? 1 : 0, "is_moderator": i == moderator ? 1 : 0,
        ]
    }

    /// Fourteen old ones, of every kind the site has, then what was added.
    private func messages(_ c: String) -> [[String: Any]] {
        let i = index(c)
        let old = i > 40 ? [] : (0..<14).map { n -> [String: Any] in
            var m = message(i, n, lines[(i + n) % lines.count], n % 3 == 1 && !(i == 6 && n == 13), start - (14 - n) * 9_000_000)
            m["read"] = n < 12 ? 1 : 0
            m["read_date"] = date(start - (13 - n) * 9_000_000)
            switch n {
            case 4: m["message"] = "[audio:\(c)|voice]"
            case 2, 3, 5, 6, 11:
                (m["message"], m["photo_url"]) = ("[\(n == 2 ? "short" : n == 6 ? "video" : "photo"):x|f\(n)]", picture("chat-photo", photo(of: "\(c)-\(n)"), "thumb"))
                m["is_live"] = n == 5 ? 1 : 0
            case 7: m["message"] = "[position:51.05,13.74]"
            case 8:
                m["message"] = "<q>Respond to : \(lines[1])</q>Not yet, tomorrow maybe"
                m["suspicious"] = i == 6 ? 1 : 0
            case 9: (m["type"], m["deleted"]) = ("flash", 1)
            case 10, 12: m["type"] = "flash"
            case 13 where i == 6: m["message"] = webcamRequest
            default: break
            }
            return m
        }
        return old + (added[c] ?? []).enumerated().map { message(i, 14 + $0, $1.text, $1.own, $1.at) }
    }

    /// A picture's number, by its message.
    private func photo(of post: String) -> Int { post.utf8.reduce(7) { ($0 * 31 + Int($1)) % 9_973 } }

    private func message(_ i: Int, _ n: Int, _ text: String, _ own: Bool, _ at: Int) -> [String: Any] {
        ["id": i * 1000 + n, "post_id": "c\(i)-\(n)", "user_uid": own ? me : "u\(i)", "date": date(at), "message": text, "type": "text", "read": 0]
    }
}

// MARK: Pictures

private func file(_ image: CGContext, _ type: String) -> Data {
    let data = NSMutableData()
    let to = CGImageDestinationCreateWithData(data, type as CFString, 1, nil)!
    CGImageDestinationAddImage(to, image.makeImage()!, nil)
    CGImageDestinationFinalize(to)
    return data as Data
}

private func canvas(_ w: Int, _ h: Int) -> CGContext {
    CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
}

private func smiley() -> Data {
    let c = canvas(96, 96)
    c.setStrokeColor(UIColor.white.cgColor)
    c.setLineWidth(7)
    c.strokeEllipse(in: CGRect(x: 6, y: 6, width: 84, height: 84))
    c.addArc(center: CGPoint(x: 48, y: 46), radius: 22, startAngle: -.pi * 0.85, endAngle: -.pi * 0.15, clockwise: false)
    c.strokePath()
    return file(c, "public.png")
}

/// Sky, sun and hills from the picture's number; tall, wide or square as the site's files are. Upwards is up here.
private func landscape(_ path: String) -> Data {
    let parts = path.split(separator: "/").map(String.init)
    let seed = Int(parts[parts.count - 2].dropFirst()) ?? 0
    let name = parts[parts.count - 1]
    var r = Dice(seed)
    let square = path.contains("avatar") || name == "croped_thumb.webp"
    let (a, b) = path.contains("video-thumb") ? (9, 16) : square ? (1, 1) : [(3, 4), (4, 3), (1, 1)][seed % 3]
    let long = name == "large.webp" ? 1200 : name == "censored.webp" ? 12 : 400
    let (w, h) = (CGFloat(long * a / max(a, b)), CGFloat(long * b / max(a, b)))
    let c = canvas(Int(w), Int(h))
    let hue = CGFloat.random(in: 0..<1, using: &r)
    func tone(_ shift: CGFloat, _ s: CGFloat, _ v: CGFloat) -> CGColor { UIColor(hue: (hue + shift).truncatingRemainder(dividingBy: 1), saturation: s, brightness: v, alpha: 1).cgColor }
    let sky = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: [tone(0.11, 0.25, 1), tone(0, 0.45, 0.95)] as CFArray, locations: nil)!
    c.drawLinearGradient(sky, start: .zero, end: CGPoint(x: 0, y: h), options: [])
    let sun = min(w, h) * 0.18
    c.setFillColor(UIColor.white.cgColor)
    c.fillEllipse(in: CGRect(x: w * .random(in: 0.2...0.7, using: &r), y: h * 0.63, width: sun, height: sun))
    for k in 0..<3 {
        let y = h * (0.5 - CGFloat(k) * 0.15)
        c.setFillColor(tone(0.33 + CGFloat(k) * 0.04, 0.45, 0.75 - CGFloat(k) * 0.18))
        c.move(to: CGPoint(x: 0, y: y - h * 0.05))
        c.addCurve(
            to: CGPoint(x: w, y: y + h * .random(in: 0...0.08, using: &r)),
            control1: CGPoint(x: w * 0.25, y: y + h * .random(in: 0...0.18, using: &r)), control2: CGPoint(x: w * 0.6, y: y - h * 0.12)
        )
        c.addLine(to: CGPoint(x: w, y: 0))
        c.addLine(to: .zero)
        c.fillPath()
    }
    return file(c, "public.jpeg")
}
#endif
