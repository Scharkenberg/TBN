/// An id the site takes and the words for it.
struct Choice: Sendable, Hashable, Identifiable {
    let id: String
    let label: String
}

struct Field: Sendable, Identifiable {
    let name: String
    let label: String
    let value: String
    let options: [Choice]
    let multiline: Bool
    let editable: Bool
    let secret: Bool
    var id: String { name }
}

/// The site's switches as last read; nil where never.
struct Switches: Sendable {
    let available: Bool?
    let invisible: Bool?
    let premium: Bool
    let ageShown: Bool?
}

/// How the site shows the own position to others.
enum LocationMode: String, Sendable, CaseIterable {
    case real, approximative, ghost
}
