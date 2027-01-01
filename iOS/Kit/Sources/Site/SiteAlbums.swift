import Foundation
import Synchronization

final class SiteAlbums: Sendable {
    private let s: Session
    private let kept = Mutex<AlbumData?>(nil)

    init(_ session: Session) { s = session }

    /// The last answer of `albums`, in memory.
    var last: AlbumData? { kept.withLock { $0 } }

    func reset() { kept.withLock { $0 = nil } }

    func albums() async throws -> AlbumData {
        let r = try await s.post("actions.php", ["action": "v5_getAlbumsDatas"])
        func list(_ key: String, _ isPrivate: Bool) throws -> [AlbumItem] {
            try r.need(key).array.map { AlbumItem(uid: $0["uid"].string, thumb: $0["thumbnail"].string, isPrivate: isPrivate, videoUuid: $0["video_uuid"].string) }
                .filter { !$0.uid.isEmpty }
        }
        let data = AlbumData(avatarUid: r["avatar_uid"].string, items: try list("photos_public", false) + list("photos_private", true))
        kept.withLock { $0 = data }
        return data
    }

    /// The MP4 the site plays for an album video.
    func videoURL(_ item: AlbumItem) async throws -> String { try await s.videoSource(item.videoUuid) }

    /// Full-size signed URLs of the own photos by uid, as the album page opens them: public and private separately.
    func largePhotos() async throws -> [String: String] {
        async let open = s.largePhotos("uid=self&type=public")
        let hidden = try await s.largePhotos("uid=self&type=private")
        return Dictionary((hidden + (try await open)).map { ($0.uid, $0.url) }) { a, _ in a }
    }

    private func act(_ action: String, _ item: AlbumItem) async throws { try await s.post("actions.php", ["action": action, "file_uid": item.uid]).done() }

    func setAvatar(_ item: AlbumItem) async throws { try await act("user_to_avatar", item) }

    func move(_ item: AlbumItem) async throws { try await act(item.isPrivate ? "privatePhotos_toPublic" : "photos_toPrivate", item) }

    func remove(_ item: AlbumItem) async throws { try await act(item.isPrivate ? "privatePhotos_remove" : "user_remove_photo", item) }

    /// A quarter turn clockwise.
    func rotate(_ item: AlbumItem) async throws { try await act(item.isPrivate ? "privatePhotos_rotate" : "user_rotate_photo", item) }

    /// The site's uploader: 1 MB chunks under one name; the last reply carries the file's name there.
    /// Into the private album, for a chat. The add call returns no uid, so the new item is found by comparing the album before and after.
    func add(_ file: Upload, progress: @escaping @Sendable (Double) -> Void) async throws -> [String] {
        let before = Set(try await albums().items.map(\.uid))
        try await upload(file, isPrivate: true, progress: progress)
        let added = try await albums().items.filter { $0.isPrivate && !before.contains($0.uid) }.map(\.uid)
        if added.isEmpty { throw SiteError.refused("Upload failed") }
        return added
    }

    func upload(_ upload: Upload, isPrivate: Bool, progress: @escaping @Sendable (Double) -> Void) async throws {
        let input = try FileHandle(forReadingFrom: upload.file)
        defer { try? input.close() }
        let size = Int(try input.seekToEnd())
        guard size > 0 else { throw SiteError.refused("Upload failed") }
        try input.seek(toOffset: 0)
        let chunk = 1 << 20
        let id = "o_" + String(now, radix: 36)
        let name = "\(id).\(upload.name.afterLast("."))"
        let chunks = (size + chunk - 1) / chunk
        let boundary = "----\(UUID().uuidString)"
        var clean = ""
        for i in 0..<chunks {
            try Task.checkCancellation()
            var body = Data()
            for (key, value) in [("name", name), ("chunk", "\(i)"), ("chunks", "\(chunks)"), ("upload_uid", id)] {
                body += Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(key)\"\r\n\r\n\(value)\r\n".utf8)
            }
            body += Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"blob\"\r\nContent-Type: \(upload.mime)\r\n\r\n".utf8)
            let part = try input.read(upToCount: chunk) ?? Data()
            body += part
            body += Data("\r\n--\(boundary)--\r\n".utf8)
            let reply = try JSON(parsing: await s.send("version5/_js/plupload/upload.php", body, type: "multipart/form-data; boundary=\(boundary)") { sent in
                progress(((Double(i * chunk) + sent * Double(part.count)) / Double(size) * 100).rounded(.down) / 100)
            })
            clean = reply["cleanFileName"].string.nonEmpty ?? clean
        }
        guard !clean.isEmpty else { throw SiteError.refused("Upload rejected") }
        try await s.post("actions.php", [
            "action": "v5_addAlbumsData", "type": isPrivate ? "private" : "public", "filename": clean, "original_name": upload.name,
            "is_video": upload.mime.hasPrefix("video") ? 1 : 0, "title": "",
        ]).done()
    }
}
