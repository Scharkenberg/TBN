import CryptoKit
import Foundation
import Synchronization

let siteHost = "www.theblowers.com"
let site = "https://\(siteHost)"
let siteURL = URL(string: "\(site)/")!
let userAgent =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36 Edg/158.0.0.0"

extension URLSessionConfiguration {
    /// For everything asked of the site.
    static var site: URLSessionConfiguration {
        let c = URLSessionConfiguration.default
        #if targetEnvironment(simulator)
        if Demo.mode != nil { c.protocolClasses = [Demo.self] }
        #endif
        return c
    }
}

/// A form's fields, in their order.
struct Fields: ExpressibleByDictionaryLiteral, Sendable {
    var fields: [(String, String)]

    init(dictionaryLiteral elements: (String, any FormValue)...) { fields = elements.flatMap { $1.fields($0) } }

    static func + (a: Fields, b: Fields) -> Fields {
        var sum = a
        sum.fields += b.fields
        return sum
    }

    private static let plain = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._*")

    var body: Data {
        func encode(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: Self.plain)! }
        return Data(fields.map { "\(encode($0))=\(encode($1))" }.joined(separator: "&").utf8)
    }
}

protocol FormValue: Sendable { func fields(_ name: String) -> [(String, String)] }

extension String: FormValue { func fields(_ name: String) -> [(String, String)] { [(name, self)] } }
extension Int: FormValue { func fields(_ name: String) -> [(String, String)] { [(name, String(self))] } }
extension Double: FormValue { func fields(_ name: String) -> [(String, String)] { [(name, String(self))] } }
extension Bool: FormValue { func fields(_ name: String) -> [(String, String)] { [(name, String(self))] } }
extension Array: FormValue where Element: FormValue { func fields(_ name: String) -> [(String, String)] { flatMap { $0.fields("\(name)[]") } } }

/// What someone waits for goes first. While a message is sent or a chat read, and that takes longer than a moment, new pictures and
/// videos wait: on a slow connection it has the line to itself, on a fast one it is over before they notice.
final class RightOfWay: Sendable {
    private let running = Mutex((count: 0, since: ContinuousClock.now))

    func first<T: Sendable>(_ work: () async throws -> T) async rethrows -> T {
        running.withLock {
            if $0.count == 0 { $0.since = .now }
            $0.count += 1
        }
        defer { running.withLock { $0.count -= 1 } }
        return try await work()
    }

    /// Never for long: what hangs must not hold up the rest.
    func giveWay() async throws {
        while running.withLock({ $0.count > 0 && (Duration.milliseconds(300) ... .seconds(8)).contains(ContinuousClock.now - $0.since) }) { try await Task.sleep(for: .milliseconds(50)) }
    }
}

private final class UploadWatch: NSObject, URLSessionTaskDelegate {
    private let tell: @Sendable (Double) -> Void

    init(_ tell: @escaping @Sendable (Double) -> Void) { self.tell = tell }

    func urlSession(_ session: URLSession, task: URLSessionTask, didSendBodyData sent: Int64, totalBytesSent: Int64, totalBytesExpectedToSend: Int64) {
        tell(Double(totalBytesSent) / Double(totalBytesExpectedToSend))
    }
}

/// The site's requests: its cookies, its one-time tokens, its way of saying no.
final class Session: Sendable {
    private struct State {
        var csrf = ""
        var tokensAt = 0
        var available: Bool?
    }

    let cookies: HTTPCookieStorage
    let http: URLSession
    let way = RightOfWay()
    /// The signed-in member's uid; empty when signed out.
    let uid = Flow("")
    /// Set on connection_needed.
    let expired = Flow(false)
    private let state = Mutex(State())
    private let tokenTurn = Turn()

    init(cookies: HTTPCookieStorage) {
        self.cookies = cookies
        let c = URLSessionConfiguration.site
        c.httpCookieStorage = cookies
        c.timeoutIntervalForRequest = 20
        // The site's own cache headers only.
        c.urlCache = URLCache(memoryCapacity: 1 << 20, diskCapacity: 8 << 20, directory: .cachesDirectory.appending(path: "http"))
        c.httpAdditionalHeaders = ["User-Agent": userAgent]
        http = URLSession(configuration: c)
    }

    private var csrf: String { state.withLock { $0.csrf } }

    /// Available now, as the site last told it.
    var available: Bool? {
        get { state.withLock { $0.available } }
        set { state.withLock { $0.available = newValue } }
    }

    private func request(_ path: String) -> URLRequest {
        var r = URLRequest(url: URL(string: path, relativeTo: siteURL)!)
        r.setValue(site, forHTTPHeaderField: "Origin")
        r.setValue("\(site)/", forHTTPHeaderField: "Referer")
        let token = csrf
        if !token.isEmpty { r.setValue(token, forHTTPHeaderField: "X-CSRF-TOKEN") }
        if path.hasPrefix("version5/popins/") { r.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With") }
        return r
    }

    private func check(_ response: URLResponse) throws {
        guard let r = response as? HTTPURLResponse, (200..<300).contains(r.statusCode) else { throw URLError(.badServerResponse) }
    }

    /// `until`: only up to the first line containing it, the rest is not downloaded.
    func get(_ path: String, fresh: Bool = false, until: String? = nil) async throws -> String {
        var r = request(path)
        if fresh { r.cachePolicy = .reloadIgnoringLocalCacheData }
        guard let until else {
            let (data, response) = try await http.data(for: r)
            try check(response)
            return String(decoding: data, as: UTF8.self)
        }
        let (bytes, response) = try await http.bytes(for: r)
        defer { bytes.task.cancel() }
        try check(response)
        var head = ""
        for try await line in bytes.lines {
            head += line + "\n"
            if line.contains(until) { break }
        }
        return head
    }

    /// The raw reply to a POST; `file` is sent as the body itself. `sent` hears which share of the body is out.
    func send(_ path: String, _ body: Data = Data(), type: String = "application/x-www-form-urlencoded", file: URL? = nil, sent: (@Sendable (Double) -> Void)? = nil) async throws -> String {
        var r = request(path)
        r.httpMethod = "POST"
        r.setValue(type, forHTTPHeaderField: "Content-Type")
        r.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With")
        if file == nil { r.httpBody = body }
        let (data, response) = if let file { try await http.upload(for: r, fromFile: file) } else { try await http.data(for: r, delegate: sent.map(UploadWatch.init)) }
        try check(response)
        return String(decoding: data, as: UTF8.self)
    }

    @discardableResult
    func post(_ path: String, _ fields: Fields) async throws -> JSON { try await call { try await self.send(path, fields.body) } }

    @discardableResult
    func post(_ path: String, file: URL, type: String) async throws -> JSON { try await call { try await self.send(path, type: type, file: file) } }

    private func call(_ ask: () async throws -> String) async throws -> JSON {
        if csrf.isEmpty { try await refreshTokens() }
        let token = csrf
        do {
            return try results(await ask())
        } catch SiteError.expired {
            // A rotated CSRF token also answers connection_needed: renewed once before giving up, unless another call did so already.
            try await refreshTokens(refused: token)
            do {
                return try results(await ask())
            } catch SiteError.expired {
                expired.send(true)
                throw SiteError.expired
            }
        }
    }

    private func results(_ body: String) throws -> JSON {
        let r = try JSON(parsing: body)["results"]
        guard case .object = r else { throw SiteError.refused("Unexpected reply") }
        let error = r["error"].string
        if error == "connection_needed" { throw r.has("error_fields") ? SiteError.rejected : SiteError.expired }
        if ["", "0", "false"].contains(error) { return r }
        let message = r["error_message"].string
        throw SiteError.refused(message.isEmpty ? "Failed" : message, code: error)
    }

    /// One status post for every caller; also keeps `available`. `active` false: a background check, not counted as activity.
    func status(first: Bool, active: Bool) async throws -> JSON {
        let r = try await post("api/users/update_status", ["action": "u_up3", "date": 0, "first": first, "user_uid": uid.value, "get_al": "", "inactif": active ? 0 : 1])
        if r.has("dispo_now") { available = r["dispo_now"].string == "1" }
        return r
    }

    private static let tokenPair = Pattern(#""(\w+)":"([^"]*)""#)

    private func tokens() async throws -> [String: String] {
        Dictionary(Self.tokenPair.all(in: try await get("runtime_tokens?v=3", fresh: true)).map { ($0[1], $0[2]) }) { _, last in last }
    }

    /// Callers at once share one fetch. `refused`: the token the site turned down; any other is newer and stays.
    func refreshTokens(refused: String? = nil) async throws {
        try await tokenTurn.run {
            let (token, at) = state.withLock { ($0.csrf, $0.tokensAt) }
            if !token.isEmpty, refused.map({ $0 != token }) ?? (now - at < 5_000) { return }
            let new = try must(await tokens()["csrf_token"], "Token")
            state.withLock {
                $0.csrf = new
                $0.tokensAt = now
            }
        }
    }

    /// In the token's turn, so no background post can replace the login token.
    func login(email: String, password: String) async throws {
        try await tokenTurn.run {
            forgetCookies()
            state.withLock { $0.csrf = "" }
            _ = try await get("en/login")
            let t = try await tokens()
            let token = try must(t["csrf_token"], "Token")
            state.withLock { $0.csrf = token }
            let sig = try must(t["login_sig"], "Token")
            let fields: Fields = ["action": "connection", "connection": 1, "email": email, "password": password, "auto": 1, "sig": sig]
            let r: JSON
            do {
                r = try results(await send("api/users/login", (fields + proof()).body))
            } catch SiteError.expired {
                throw SiteError.refused("Sign-in failed")
            }
            guard r["complete"].string == "1" else {
                let message = r["error_message"].string
                throw SiteError.refused(message.isEmpty ? "Sign-in failed" : message)
            }
            expired.send(false)
            state.withLock { $0.tokensAt = 0 }
        }
        try await refreshTokens()
        keepCookies()
    }

    /// The system drops cookies without an end when the app does; a phone's app is closed far more often than a browser.
    func keepCookies() {
        for c in cookies.cookies(for: siteURL) ?? [] where c.isSessionOnly {
            var p = c.properties ?? [:]
            p[.discard] = nil
            p[.expires] = Date.now.addingTimeInterval(365 * 86_400)
            if let kept = HTTPCookie(properties: p) { cookies.setCookie(kept) }
        }
    }

    private func forgetCookies() { cookies.cookies(for: siteURL)?.forEach(cookies.deleteCookie) }

    /// The site's proof of work: a nonce whose SHA-256 starts with three zero hex digits.
    func proof() -> Fields {
        let (at, token) = (now, csrf)
        let nonce = (0...).first {
            var digest = SHA256.hash(data: Data("\(token)_\(at)_\($0)".utf8)).makeIterator()
            return digest.next() == 0 && digest.next()! < 16
        }!
        let sum = token.utf16.prefix(10).reduce(0) { $0 + Int($1) }
        return ["fp": fingerprint, "js_ts": at, "js_proof": sum * at, "js_nonce": nonce, "csrf_token": token]
    }

    var fingerprint: String {
        let zone = TimeZone.current
        return "1920,1032,1920,1080,24,1920,945,1920,945,1920,1032,1,\(-zone.secondsFromGMT() / 60),0,8,8,0,1,1,Win32,en-US|en,"
            + "ANGLE (Intel  Intel(R) UHD Graphics (0x00009A49) Direct3D11 vs_5_0 ps_5_0  D3D11),\(zone.identifier),8,1,1,0,0,1,0,1,4g,50,10,0,"
            + "Windows,Chromium~158|Microsoft Edge~158|Not)A;Brand~99,Google Inc. (Intel),0,0,1,5"
    }

    /// Signed out: nothing of the previous account stays.
    func reset() {
        forgetCookies()
        state.withLock { $0 = State() }
        uid.send("")
        expired.send(false)
        http.configuration.urlCache?.removeAllCachedResponses()
    }
}
