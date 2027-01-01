import Foundation

/// Milliseconds since 1970, as the site's own values and the cache have them.
var now: Int { Int(Date.now.timeIntervalSince1970 * 1000) }

let dayMs = 86_400_000

/// Between refreshes that only keep statuses and places up to date: three times as long in Low Power Mode.
func pace(_ ms: Int) -> Int { ProcessInfo.processInfo.isLowPowerModeEnabled ? ms * 3 : ms }

/// When something was, as the window it fell in: the site only says "2 hours ago", rounded down, for all but messages.
/// A window of a minute or two is as good as exact.
struct Moment: Sendable, Hashable, Codable {
    let from: Int
    let to: Int
    var at: Int { (from + to) / 2 }

    /// What two readings of the same event leave possible; nil when they contradict each other (it happened again).
    func and(_ o: Moment) -> Moment? {
        let (a, b) = (max(from, o.from), min(to, o.to))
        return a <= b ? Moment(from: a, to: b) : nil
    }
}
