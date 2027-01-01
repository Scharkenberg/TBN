import SwiftUI

/// Visits and the blocklist.
struct PeopleView: View {
    let kind: ListKind
    @Environment(AppModel.self) private var app

    var body: some View {
        let people = app.site.people
        PeopleList(kind: kind, pager: Pager(batch: 20) { try await people.ids(kind) } cards: { try await people.cards(kind, $0) })
    }
}

private struct PeopleList: View {
    let kind: ListKind
    @State private var pager: Pager<Listed>
    @Environment(AppModel.self) private var app
    @Environment(Nav.self) private var nav
    @Environment(Notices.self) private var notices
    @Environment(\.palette) private var p
    @State private var readAt = 0

    init(kind: ListKind, pager: Pager<Listed>) {
        self.kind = kind
        self.pager = pager
    }

    var body: some View {
        Paged(pager: pager, empty: kind == .blocked ? "No blocked members" : "No visits", symbol: kind == .blocked ? "nosign" : "eye") { items in
            List(items) { person in
                ListedRow(person: person, kind: kind) { nav.open(.profile(person.uid)) }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(person.id == items.first?.id ? .hidden : .automatic, edges: .top)
                    .listRowInsets(EdgeInsets(top: Space.md, leading: 16, bottom: Space.md, trailing: 16))
                    .swipeActions {
                        Button(kind == .blocked ? "Unblock" : "Remove", systemImage: kind == .blocked ? "checkmark.circle" : "trash", role: kind == .blocked ? nil : .destructive) { remove(person) }
                    }
                    .onAppear { pager.shown(person) }
            }
            .listStyle(.plain)
            .refreshable { await pager.refresh { if kind == .visits { await app.locator.locateForPull(notices.fail) } } }
        }
        .readable().page()
        .navigationTitle(kind.rawValue)
        .navigationBarTitleDisplayMode(.inline)
        .task {
            // Shown again within 2 min it stays as it is.
            guard now - readAt > 120_000 else { return }
            if pager.items == nil { pager.items = app.site.people.shown.withLock { $0[kind] } }
            await pager.refresh()
            guard pager.error == nil else { return }
            readAt = now
            // Seen once the fresh first page is in, as the site's "read all": this visit still shows which were new.
            if kind == .visits { await app.visitsSeen() }
        }
        .onChange(of: pager.items) { app.site.people.shown.withLock { $0[kind] = pager.items } }
    }

    private func remove(_ person: Listed) {
        Task {
            await attempt(notices.fail) {
                try await app.site.people.remove(kind, person)
                pager.remove(person)
                if kind == .blocked { app.unblocked(person.uid) }
            }
        }
    }
}

private struct ListedRow: View {
    let person: Listed
    let kind: ListKind
    let open: () -> Void
    @Environment(\.palette) private var p

    var body: some View {
        HStack(spacing: Space.lg) {
            CardLink(uid: person.uid) { Avatar(url: person.avatar, presence: person.presence) }.accessibilityLabel("Profile card")
            Button(action: open) {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: Space.sm) {
                        NameAge(name: person.name, age: person.age)
                        if kind == .visits, person.unread { Circle().fill(p.accent).frame(width: 8, height: 8).accessibilityLabel("New") }
                    }
                    // When first: a long city gives way to it.
                    Text([person.at?.label() ?? "", person.city].filter { !$0.isEmpty }.joined(separator: " · ")).font(.footnote).foregroundStyle(p.textSecondary).lineLimit(1)
                }
                .frame(maxWidth: .infinity, minHeight: AvatarSize.lg, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.press)
        }
    }
}
