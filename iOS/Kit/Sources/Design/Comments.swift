import SwiftUI

struct Stars: View {
    let n: Int
    @Environment(\.palette) private var p

    var body: some View {
        HStack(spacing: 1) { ForEach(1...5, id: \.self) { Image(systemName: $0 <= n ? "star.fill" : "star") } }
            .font(.caption2).foregroundStyle(p.recent).accessibilityElement().accessibilityLabel("\(n) of 5")
    }
}

/// A testimonial, or a comment on a video.
struct CommentCard: View {
    let comment: Comment
    var delete: (() -> Void)?
    @Environment(Nav.self) private var nav
    @Environment(\.palette) private var p

    var body: some View {
        VStack(alignment: .leading, spacing: Space.md) {
            HStack(spacing: Space.md) {
                CardLink(uid: comment.userUid) { Avatar(url: comment.avatar, size: AvatarSize.sm) }.accessibilityLabel("Profile card")
                Button { nav.open(.profile(comment.userUid)) } label: {
                    VStack(alignment: .leading, spacing: 1) {
                        NameAge(name: comment.name, age: comment.age)
                        if let at = comment.at { Text(at.label()).font(.caption).foregroundStyle(p.textSecondary) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                if comment.rating > 0 { Stars(n: comment.rating) }
                if comment.deletable, let delete { Button("Delete", systemImage: "trash", action: delete).labelStyle(.iconOnly).foregroundStyle(p.textSecondary) }
            }
            .buttonStyle(.plain)
            if !comment.text.isEmpty {
                Text(comment.text).font(.subheadline).padding(.leading, Space.lg).overlay(alignment: .leading) { Capsule().fill(p.accent.opacity(0.5)).frame(width: 3) }
            }
        }
        .padding(Space.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card()
    }
}
