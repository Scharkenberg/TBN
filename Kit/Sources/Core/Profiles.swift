/// A favorite set or cleared: lists and cards follow at once, wherever it was toggled.
struct FavoriteChange: Sendable {
    let uid: String
    let on: Bool
}

struct Photo: Sendable, Hashable, Identifiable {
    let uid: String
    var url: String
    let video: Bool
    var id: String { uid }
}

struct Comment: Sendable, Equatable, Identifiable {
    let id: String
    /// The writer's uid; their name links to their profile.
    let userUid: String
    let name: String
    let age: String
    let avatar: String
    let text: String
    let at: Moment?
    let rating: Int
    /// The site shows a delete control on this card.
    let deletable: Bool
}

struct Profile: Sendable, Equatable {
    var member: Member
    let serology: String
    /// The site tells them on the profile page only; cards show those of profiles opened before.
    let socials: [Social]
    let photos: [Photo]
    var comments: [Comment]
    var moreComments: Bool
    let own: Bool
    /// All testimonials, as the site's heading counts them; at least those loaded.
    var commentCount: Int
    /// The one-time values of the page it was read from, for `SiteProfiles.visit`.
    let visitKeys: VisitKeys?

    struct VisitKeys: Sendable, Equatable {
        let tako: String
        let toka: String
    }
}

let stolenPhotos = "usurpation"

let reportTypes = [
    Choice(id: "prostitution", label: "Prostitution"), Choice(id: "mineur", label: "Minor"), Choice(id: "drogue", label: "Drugs"),
    Choice(id: "haine", label: "Hate speech"), Choice(id: "menace", label: "Threat"), Choice(id: "publicite", label: "Advertising"),
    Choice(id: "zoophilie", label: "Zoophilia"), Choice(id: "pedophilie", label: "Pedophilia"), Choice(id: stolenPhotos, label: "Stolen photos"),
    Choice(id: "arnaque", label: "Scam"), Choice(id: "autre", label: "Other"),
]
