struct Video: Sendable, Hashable, Codable, Identifiable {
    let uid: String
    let uuid: String
    let userUid: String
    let title: String
    let duration: String
    let thumb: String
    let userName: String
    let userAge: String
    /// 0 to 5 stars.
    let rating: Int
    /// The site's line under the title: grades, views.
    let stats: String
    let posted: Moment?
    var id: String { uid }
}

struct VideoFilter: Sendable, Codable, Equatable {
    var keyword = ""
    var order = "dates"
    var visited = "all"
    var minAge = 18
    var maxAge = 99

    /// The own videos, as `visited`.
    static let mine = "my_videos"

    var key: String { "\(order)|\(visited)|\(minAge)|\(maxAge)|\(keyword)" }
}

/// `mine` is the own grade (0 when none) and `myComment` its text, as the site's rating form holds them.
struct VideoDetails: Sendable {
    let stats: String
    let posted: Moment?
    let commentsTitle: String
    let comments: [Comment]
    let mine: Int
    let myComment: String
}
