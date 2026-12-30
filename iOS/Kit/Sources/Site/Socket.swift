import Foundation

private let siteName = "lespompeurs"

/// The site's live connection (socket.io over a WebSocket).
actor Socket {
    nonisolated let events = Flow<ChatEvent>()
    /// Whose chat an own message, flash or removal changed: no event tells of those.
    nonisolated let touched = Flow<String>()
    nonisolated let connected = Flow(false)

    private let s: Session
    private var task: URLSessionWebSocketTask?
    private var lastPing = ContinuousClock.now
    private var watchdog: Task<Void, Never>?
    private let tokenTurn = Turn()
    private var token = ""
    private var expiration = 0

    init(_ session: Session) { s = session }

    private func emit(_ event: String, _ channelUid: String, _ extra: [String: JSON] = [:]) async throws {
        guard let task else { throw URLError(.notConnectedToInternet) }
        try await tokenTurn.run {
            if expiration - 30 <= now / 1000 {
                let r = try await s.post("api/chat/get_node_token", [:])
                token = r["token"].string
                expiration = r["expiration"].int
            }
        }
        var data = extra
        data["channelID"] = .string("\(siteName)|U|\(channelUid)")
        data["memberUID"] = .string(s.uid.value)
        data["site_name"] = .string(siteName)
        data["token"] = .string(token)
        data["expiration"] = .int(expiration)
        try await task.send(.string("42" + JSON.array([.string(event), .object(data)]).encoded))
    }

    /// Best effort: the HTTP call already did the work.
    func notify(_ userUid: String, _ kind: ChatEvent.Kind, _ vars: JSON = .null) async {
        if [.message, .flash, .deleted].contains(kind) { touched.send(userUid) }
        try? await emit("notificationsUpdated", userUid, ["type": .string(kind.rawValue), "vars": vars])
    }

    func start() {
        guard task == nil else { return }
        #if targetEnvironment(simulator)
        if Demo.mode != nil { return connected.send(true) }
        #endif
        var r = URLRequest(url: URL(string: "https://socket.theblowers.com/socket.io/?EIO=4&transport=websocket")!)
        r.setValue(site, forHTTPHeaderField: "Origin")
        // The server pings; the watchdog below knows how often.
        r.timeoutInterval = 300
        let ws = s.http.webSocketTask(with: r)
        task = ws
        ws.resume()
        Task {
            while case .string(let text)? = try? await ws.receive(), ws === task { await received(text, ws) }
            dropped(ws)
        }
    }

    private func received(_ text: String, _ ws: URLSessionWebSocketTask) async {
        if text == "2" {
            lastPing = .now
            try? await ws.send(.string("3"))
        } else if text.hasPrefix("0") {
            guard let o = try? JSON(parsing: String(text.dropFirst())), o["pingInterval"].int > 0 else { return }
            watch(ws, .milliseconds(o["pingInterval"].int + o["pingTimeout"].int))
            try? await ws.send(.string("40"))
        } else if text.hasPrefix("40") {
            // Beside the reading, which must go on.
            Task { do { try await emit("subscribeChannel", s.uid.value) } catch { dropped(ws) } }
        } else if text.hasPrefix("42") {
            heard((try? JSON(parsing: String(text.dropFirst(2))))?.array ?? [])
        }
    }

    private func heard(_ a: [JSON]) {
        switch a.first?.string {
        case "subscribeChannel:success": connected.send(true)
        case "notificationsUpdated" where a.count > 1:
            let type = a[1]["type"].string
            let vars = a[1]["vars"]
            // The site reads the chat on each of its webcam_request_ events too.
            guard let kind = type.hasPrefix("webcam_request_") ? .message : ChatEvent.Kind(rawValue: type) else { return }
            events.send(ChatEvent(
                kind: kind, userUid: a[1]["memberUID"].string, lastMessageId: vars["last_message_id"].int, postId: vars["post_id"].string,
                reacts: vars["newReacts"].string, translation: vars["translation"].string
            ))
        default: break
        }
    }

    /// No ping within the server's own window: the connection is dead even if nothing noticed. Sleeps to the deadline; no periodic wake-ups.
    private func watch(_ ws: URLSessionWebSocketTask, _ window: Duration) {
        lastPing = .now
        watchdog?.cancel()
        watchdog = Task {
            while !Task.isCancelled, ContinuousClock.now - lastPing < window { try? await Task.sleep(until: lastPing + window + .seconds(1), clock: .continuous) }
            if !Task.isCancelled { dropped(ws) }
        }
    }

    private func dropped(_ ws: URLSessionWebSocketTask) {
        if ws === task { stop() }
    }

    func stop() {
        task?.cancel(with: .normalClosure, reason: nil)
        task = nil
        watchdog?.cancel()
        connected.send(false)
    }

    /// Signed out: the token belonged to that session.
    func reset() {
        stop()
        expiration = 0
    }
}
