import Foundation
import Synchronization

/// The times of visits, comments and videos, kept by id: each look at one narrows its window, and one seen within the hour
/// stays exact to the minute for good.
final class Moments: Sendable {
    private struct State {
        var known: [String: Moment]?
        var dirty = false
        var written = 0
    }

    private let file: URL
    private let state = Mutex(State())

    init(_ file: URL) { self.file = file }

    /// What the site's `words`, read at `at`, say of `id`.
    func at(_ id: String, _ words: String, _ at: Int = now) -> Moment? {
        guard let m = moment(words, at) else { return nil }
        return state.withLock {
            let old = known(&$0)[id]
            let new = old?.and(m) ?? m
            if new != old {
                $0.known![id] = new
                $0.dirty = true
                // Once a minute at most, and as the app is left.
                if now - $0.written > 60_000 { write(&$0) }
            }
            return new
        }
    }

    func save() { state.withLock { write(&$0) } }

    private func known(_ s: inout State) -> [String: Moment] {
        if s.known == nil {
            let lines = ((try? String(contentsOf: file, encoding: .utf8)) ?? "").split(separator: "\n").map { $0.split(separator: " ") }
            s.known = Dictionary(lines.compactMap { l in
                guard l.count == 3, let from = Int(l[1]), let to = Int(l[2]) else { return nil }
                return (String(l[0]), Moment(from: from, to: to))
            }) { _, last in last }
        }
        return s.known!
    }

    private func write(_ s: inout State) {
        guard s.dirty, var all = s.known else { return }
        if all.count > 3000 {
            all = Dictionary(uniqueKeysWithValues: all.sorted { $0.value.to > $1.value.to }.prefix(2500).map { ($0.key, $0.value) })
            s.known = all
        }
        let text = all.map { "\($0.key) \($0.value.from) \($0.value.to)" }.joined(separator: "\n")
        guard (try? Data(text.utf8).write(to: file, options: .atomic)) != nil else { return }
        s.dirty = false
        s.written = now
    }

    func reset() {
        state.withLock { $0 = State() }
        try? FileManager.default.removeItem(at: file)
    }
}
