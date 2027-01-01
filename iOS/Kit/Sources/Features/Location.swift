import CoreLocation
import SwiftUI

/// What came of sending the device's position.
enum Located: Equatable {
    case sent
    /// The user set the position by hand.
    case fixed
    case hidden, denied, off, noFix
    case failed(String)

    /// Why the site still has the old one, where a new one was expected.
    var note: String? {
        switch self {
        case .sent, .fixed, .hidden: nil
        case .denied: "Location access needed"
        case .off: "Location is off on the device"
        case .noFix: "No location yet"
        case .failed(let message): message
        }
    }
}

private enum Heard: Sendable {
    /// `still`: the device lies still, so that a fix is as good as new whatever its age.
    case fix(CLLocation, limited: Bool, still: Bool), denied, off
    /// The first answer has waited long enough.
    case due
}

/// Core Location's own stream for at most 30 s, the question for access not counted. The caller holds the session that asks it.
private func listen(asking: Bool) -> AsyncStream<Heard> {
    AsyncStream { heard in
        @Sendable func clock() async {
            try? await Task.sleep(for: .seconds(4))
            heard.yield(.due)
            try? await Task.sleep(for: .seconds(26))
            heard.finish()
        }
        let work = Task {
            await withDiscardingTaskGroup { group in
                var asking = asking
                if !asking { group.addTask { await clock() } }
                do {
                    for try await u in CLLocationUpdate.liveUpdates() {
                        if u.authorizationRequestInProgress { continue }
                        if asking {
                            asking = false
                            group.addTask { await clock() }
                        }
                        if u.authorizationDeniedGlobally { heard.yield(.off) }
                        else if u.authorizationDenied || u.authorizationRestricted { heard.yield(.denied) }
                        else if let at = u.location { heard.yield(.fix(at, limited: u.accuracyLimited, still: u.stationary)) }
                    }
                } catch {}
            }
        }
        heard.onTermination = { _ in work.cancel() }
    }
}

/// Which fixes are sent: at most two, the second better than the first.
private struct Chosen {
    /// `last`: nothing better is looked for. `held`: what the device knew from before.
    struct Fix {
        let at: CLLocation
        var last = false
        var held = false
    }

    private var best: CLLocation?
    private var older: CLLocation?
    private var given: Fix?
    private var due = false

    /// A fix to send now.
    mutating func take(_ heard: Heard) -> Fix? {
        switch heard {
        case .denied, .off: return nil
        case .due: due = true
        case .fix(let at, let limited, let still):
            // Approximate access: the system gives a new one only now and then, so whatever it has.
            if limited { return Fix(at: at, last: true) }
            if at.horizontalAccuracy < 0 { return nil }
            if !still, at.timestamp.timeIntervalSinceNow < -10 {
                if older.map({ at.timestamp >= $0.timestamp }) ?? true { older = at }
            } else {
                // In place of an older one any good one, else only one much better.
                if let given { return at.horizontalAccuracy <= (given.held ? 50 : min(50, given.at.horizontalAccuracy / 2)) ? Fix(at: at, last: true) : nil }
                if at.horizontalAccuracy <= 20 { return Fix(at: at, last: true) }
                if best.map({ at.horizontalAccuracy <= $0.horizontalAccuracy }) ?? true { best = at }
            }
        }
        guard due, given == nil else { return nil }
        given = best.map { Fix(at: $0) } ?? older.map { Fix(at: $0, held: true) }
        return given
    }
}

/// The device's position on the site: when and how it is sent, and what came of it.
@MainActor @Observable
final class Locator {
    struct Attempt: Codable, Identifiable {
        let at: Int
        let line: String
        var id: Int { at }
    }

    private struct Kept: Codable {
        /// Off until the user picks the device's location.
        var device = false
        var city = ""
        var sentAt = 0
        /// The last one sent. Optional, as what an older version kept lacks it.
        var place: Place?
        var fix = ""
        var attempts: [Attempt] = []
        /// How the map shows the user; hidden means the position is never sent.
        var display = ""
        var displayRead = 0
    }

    /// Callers at the same time share one attempt.
    @MainActor private final class Answer {
        private(set) var value: Located?
        private var waiting: [CheckedContinuation<Located, Never>] = []

        func give(_ value: Located) {
            if self.value != nil { return }
            self.value = value
            waiting.forEach { $0.resume(returning: value) }
        }

        func wait() async -> Located {
            if let value { return value }
            return await withCheckedContinuation { waiting.append($0) }
        }
    }

    private let site: Site
    private var kept: Kept { didSet { UserDefaults.standard.set(try? JSONEncoder().encode(kept), forKey: "location") } }
    @ObservationIgnored private var answer: Answer?
    @ObservationIgnored private var searching: Task<Void, Never>?

    init(_ site: Site) {
        self.site = site
        kept = UserDefaults.standard.data(forKey: "location").flatMap { try? JSONDecoder().decode(Kept.self, from: $0) } ?? Kept()
    }

    var device: Bool {
        get { kept.device }
        set { kept.device = newValue }
    }
    var city: String {
        get { kept.city }
        set { kept.city = newValue }
    }
    var sentAt: Int { kept.sentAt }
    var fix: String { kept.fix }
    var attempts: [Attempt] { kept.attempts }
    var display: LocationMode? {
        get { LocationMode(rawValue: kept.display) }
        set { kept.display = newValue?.rawValue ?? "" }
    }

    func readDisplay() async throws {
        display = try await site.locationDisplay()
        kept.displayRead = now
    }

    /// The device's position sent now, a fresh one or else the last it knew, and the one way to send it; `by`: what asked. Answers once the first is sent, or
    /// with why none was; the attempt goes on for a better one. The next attempt takes the place of what still searches.
    func locate(_ by: String) async -> Located {
        if let answer, answer.value == nil { return await answer.wait() }
        searching?.cancel()
        let answer = Answer()
        self.answer = answer
        searching = Task { answer.give(await send(by) { answer.give(.sent) }) }
        return await answer.wait()
    }

    /// Before a pull's own fetch, the fresh position it is to start from, waited for at most 8 s: one that comes later is still sent, and the
    /// lists search again from there. Why there is none is said once that is certain, however late.
    func locateForPull(_ say: @escaping @MainActor (String) -> Void) async {
        let asked = Task<Void, any Error> { if let note = await locate("pull").note { say(note) } }
        _ = await Kit.answer(of: asked, within: .seconds(8))
    }

    /// Where the device is, to show or send, whatever the site has. Not where it was: that may be streets away.
    func here() async -> Place? {
        let access = CLServiceSession(authorization: .whenInUse)
        defer { access.invalidate() }
        var choice = Chosen()
        for await heard in listen(asking: CLLocationManager().authorizationStatus == .notDetermined) {
            switch heard {
            case .denied, .off: return nil
            default: if let fix = choice.take(heard), !fix.held { return Place(lat: fix.at.coordinate.latitude, lng: fix.at.coordinate.longitude) }
            }
        }
        return nil
    }

    /// Not while the map hides the user, a mode read again from the site at most hourly, beside the fix (it can change in a browser).
    private func send(_ by: String, sent: () -> Void) async -> Located {
        func ended(_ result: Located, _ outcome: String) -> Located {
            kept.attempts = Array(([Attempt(at: now, line: "\(by) · \(outcome)")] + kept.attempts).prefix(6))
            return result
        }
        guard device else { return .fixed }
        let access = CLServiceSession(authorization: .whenInUse)
        defer { access.invalidate() }
        let mode = display != nil && now - kept.displayRead < 3_600_000 ? nil : Task { try await readDisplay() }
        if display == .ghost { _ = await mode?.result }
        if display == .ghost { return ended(.hidden, "hidden, not sent") }
        var choice = Chosen()
        var result: Located?
        for await heard in listen(asking: CLLocationManager().authorizationStatus == .notDetermined) {
            if case .denied = heard { return ended(.denied, "no access") }
            if case .off = heard { return ended(.off, "location off") }
            guard let chosen = choice.take(heard) else { continue }
            let at = chosen.at
            // The mode last known holds when the site does not answer; without one nothing is sent.
            if case .failure(let error)? = await mode?.result, display == nil { return ended(.failed(error.friendly), "not sent: \(error.friendly.lowercased())") }
            if display == .ghost { return ended(.hidden, "hidden, not sent") }
            let place = Place(lat: at.coordinate.latitude, lng: at.coordinate.longitude)
            // Opened where the last one was sent from, by less than what makes the lists search again: a better one is not worth 30 s of GPS.
            let stayed = by == "open" && result != .sent && !chosen.held && at.horizontalAccuracy <= 100
                && now - kept.sentAt < dayMs && kept.place.map { $0.km(to: place) < 0.2 } ?? false
            let fix = "±\(Int(at.horizontalAccuracy)) m" + (chosen.held ? " (held)" : "")
            do {
                kept.city = try await update(place, at.horizontalAccuracy)
                kept.sentAt = now
                kept.place = place
                kept.fix = fix
                result = ended(.sent, stayed ? "\(fix) · sent, not moved" : "\(fix) · sent")
                sent()
                if stayed { break }
            } catch {
                if error.isCancellation { break }
                let failed = ended(.failed(error.friendly), "\(fix) · not sent: \(error.friendly.lowercased())")
                if result != .sent { result = failed }
            }
            if chosen.last { break }
        }
        if let result { return result }
        return Task.isCancelled ? .noFix : ended(.noFix, "no fix in 30 s")
    }

    /// Without a connection again after 2 s, then 6 s.
    private func update(_ place: Place, _ accuracy: Double) async throws -> String {
        for wait in [2, 6] {
            do { return try await site.updateLocation(place, accuracy: accuracy) } catch let error as URLError where error.code != .cancelled { try await Task.sleep(for: .seconds(wait)) }
        }
        return try await site.updateLocation(place, accuracy: accuracy)
    }

    /// Signed out: nothing of the account's place stays.
    func clear() {
        searching?.cancel()
        kept = Kept()
    }
}

/// Where the site has the user, from the device or by hand, and how the map shows it.
struct LocationView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p
    @State private var busy = false
    @State private var error: String?

    private var locator: Locator { app.locator }

    var body: some View {
        Form {
            Section {
                Picker("Source", selection: Binding { locator.device } set: { pick(device: $0) }) {
                    Text("Device").tag(true)
                    Text("Fixed").tag(false)
                }
                .pickerStyle(.inline).labelsHidden()
            } header: {
                Text("Source")
            } footer: {
                VStack(alignment: .leading) {
                    Text(locator.device ? "Sent on open and refresh" : "Long press the map to set it")
                    if !locator.device { Text(last) }
                    if let error { Text(error).foregroundStyle(p.error) }
                }
            }
            .listRowBackground(p.row)
            if locator.device {
                Section { Button("Update now") { pick(device: true) } } footer: { Text(last) }.listRowBackground(p.row)
            }
            Section("Shown on the map") {
                Picker("Shown on the map", selection: Binding { locator.display } set: { show($0) }) {
                    ForEach(LocationMode.allCases, id: \.self) { Text($0.label).tag(Optional($0)) }
                }
                .pickerStyle(.inline).labelsHidden()
            }
            .listRowBackground(p.row)
            if locator.device, !locator.attempts.isEmpty {
                Section("Last updates") {
                    ForEach(locator.attempts) { Text("\(Moment(from: $0.at, to: $0.at).label(short: true)) \($0.line)").font(.footnote).foregroundStyle(p.textSecondary) }
                }
                .listRowBackground(p.row)
            }
        }
        .readable().page()
        .navigationTitle("Location")
        .toolbar { if busy { ToolbarItem { ProgressView() } } }
        .task { await run { try await locator.readDisplay() } }
    }

    private var last: String {
        let sent = locator.device && locator.sentAt > 0
        return [locator.city, sent ? Moment(from: locator.sentAt, to: locator.sentAt).label(short: true) : "", sent ? locator.fix : ""].filter { !$0.isEmpty }.joined(separator: " · ")
    }

    private func run(_ work: @MainActor () async throws -> Void) async {
        busy = true
        error = nil
        await attempt({ error = $0 }, work)
        busy = false
    }

    private func pick(device: Bool) {
        locator.device = device
        Task {
            await run {
                if device {
                    let result = await locator.locate("update")
                    if let note = result == .hidden ? "Hidden: not sent" : result.note { throw SiteError.refused(note) }
                } else {
                    do { try await app.site.disableLocation() } catch {
                        locator.device = true
                        throw error
                    }
                }
            }
        }
    }

    private func show(_ mode: LocationMode?) {
        guard let mode else { return }
        let was = locator.display
        locator.display = mode
        Task {
            await run {
                do { try await app.site.setLocationDisplay(mode) } catch {
                    locator.display = was
                    throw error
                }
            }
        }
    }
}

private extension LocationMode {
    var label: String {
        switch self {
        case .real: "Precise"
        case .approximative: "Approximate"
        case .ghost: "Hidden"
        }
    }
}
