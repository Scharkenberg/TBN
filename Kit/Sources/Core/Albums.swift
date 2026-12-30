import Foundation

/// `videoUuid`: empty for photos.
struct AlbumItem: Sendable, Hashable, Identifiable {
    let uid: String
    let thumb: String
    let isPrivate: Bool
    let videoUuid: String
    var id: String { uid }
    var video: Bool { !videoUuid.isEmpty }
}

struct AlbumData: Sendable, Equatable {
    let avatarUid: String
    let items: [AlbumItem]
}

/// A file to send, on disk: it is read a chunk at a time.
struct Upload: Sendable {
    let name: String
    let mime: String
    let file: URL
}
