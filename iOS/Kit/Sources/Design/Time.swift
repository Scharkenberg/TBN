import Foundation

// Day and time as the app writes them: always 24-hour, in English like every other word of it.

private let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
private let weekdays = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"]
private let calendar = {
    var c = Calendar(identifier: .gregorian)
    c.timeZone = .autoupdatingCurrent
    return c
}()

private func parts(_ t: Int) -> DateComponents {
    calendar.dateComponents([.year, .month, .day, .weekday, .hour, .minute], from: Date(timeIntervalSince1970: Double(t) / 1000))
}

private func two(_ n: Int) -> String { n < 10 ? "0\(n)" : "\(n)" }

func hhmm(_ t: Int) -> String {
    let c = parts(t)
    return "\(two(c.hour!)):\(two(c.minute!))"
}

/// The local day number of `t`.
func dayOf(_ t: Int) -> Int { (t / 1000 + TimeZone.current.secondsFromGMT(for: Date(timeIntervalSince1970: Double(t) / 1000))) / 86_400 }

/// The day in words: "Today", "Yesterday", "Mon", "14 Dec", "14 Dec 2025". `full`: the weekday in full.
func dayLabel(_ t: Int, full: Bool = false) -> String {
    let c = parts(t)
    switch dayOf(now) - dayOf(t) {
    case 0: return "Today"
    case 1: return "Yesterday"
    case 2...6: return full ? weekdays[c.weekday! - 1] : String(weekdays[c.weekday! - 1].prefix(3))
    default: return "\(c.day!) \(months[c.month! - 1])" + (parts(now).year == c.year ? "" : " \(c.year!)")
    }
}

/// `at` in a sentence: "Seen today 13:27".
func seen(_ at: String) -> String { "Seen " + at.replacing("Today", with: "today").replacing("Yesterday", with: "yesterday") }

/// Day and time: "Today 13:27", "Mon 09:12", "14 Dec 2025 09:12".
func seenTime(_ t: Int) -> String { "\(dayLabel(t)) \(hhmm(t))" }

func dateTime(_ t: Int) -> String {
    let c = parts(t)
    return "\(weekdays[c.weekday! - 1].prefix(3)) \(c.day!) \(months[c.month! - 1]) \(c.year!), \(hhmm(t))"
}

extension Moment {
    /// Day and time, never as "ago"; "~" before what the site leaves open: the time to the nearest 5 min where it counts hours, the day
    /// where it counts days, weeks or months, the year where it counts years. `short`: today's day left out.
    func label(short: Bool = false) -> String {
        let width = to - from
        let exact = width <= 120_000
        let t = exact ? at : at - at % 300_000
        if width > 60 * dayMs { return "~\(parts(t).year!)" }
        if width > dayMs / 2 { return (dayOf(from) == dayOf(to - 1) ? "" : "~") + dayLabel(t) }
        return (exact ? "" : "~") + (short && dayOf(t) == dayOf(now) ? hhmm(t) : seenTime(t))
    }
}

/// Last online, one way everywhere: "Online", else day and time (`short`: "13:27" today). A chat partner's exact time (`inChat`) when it fits
/// what the site says now (it may have moved on since), else the site's.
func seenLabel(_ m: Member, inChat exact: Int?, short: Bool = false) -> String {
    var at = m.seen
    if m.presence != .online, let exact, at.map({ $0.from - ($0.to - $0.from) / 2 ... $0.to + 60_000 ~= exact }) ?? true { at = Moment(from: exact, to: exact) }
    guard let at else { return m.presence == .online ? "Online" : "" }
    return short ? at.label(short: true) : seen(at.label())
}

/// A length of play: "0:07", "1:02:07".
func playTime(_ seconds: Double) -> String {
    let s = seconds.isFinite ? Int(seconds) : 0
    return s >= 3600 ? "\(s / 3600):\(two(s / 60 % 60)):\(two(s % 60))" : "\(s / 60):\(two(s % 60))"
}

/// A count for a badge: up to 9999 in full, then three significant digits with K or M in the device's number format.
func countLabel(_ n: Int) -> String {
    n < 10_000 ? "\(n)" : n.formatted(.number.notation(.compactName).precision(.significantDigits(3)))
}
