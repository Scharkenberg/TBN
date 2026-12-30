import CoreTransferable
import Foundation
import UniformTypeIdentifiers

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

/// A file picked in Photos or shared: its own copy, as the picked one is there only for a moment.
extension Upload: Transferable {
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .movie) { try Upload(copying: $0.file) }
        FileRepresentation(importedContentType: .image) { try Upload(copying: $0.file) }
    }

    init(copying from: URL) throws {
        let file = URL.temporaryDirectory.appending(path: "\(UUID()).\(from.pathExtension)")
        try FileManager.default.copyItem(at: from, to: file)
        self.init(name: from.lastPathComponent, mime: UTType(filenameExtension: from.pathExtension)?.preferredMIMEType ?? "image/jpeg", file: file)
    }
}
