import SwiftUI

/// A list of ids fetched once, cards in batches; the cursor counts ids asked for, so a short page cannot repeat one. One load at a time;
/// a refresh takes the place of a running page.
@MainActor @Observable
final class Pager<Item: Identifiable & Sendable> where Item.ID == String {
    /// nil until the first page is in; a kept one may be put here first.
    var items: [Item]?
    private(set) var loading = false
    private(set) var error: String?
    /// What `error` is about: the fresh list, else a further page.
    private(set) var refreshFailed = false
    /// Counts finished fresh loads: a list that takes the shown one's place starts at its top.
    private(set) var resets = 0

    private let batch: Int
    private let ids: @MainActor () async throws -> [String]
    private let cards: @MainActor ([String]) async throws -> [Item]
    /// Before each further page: lets a running reorder of the rest finish first.
    private let beforeMore: @MainActor () async -> Void
    @ObservationIgnored private var all: [String] = []
    @ObservationIgnored private var next = 0
    @ObservationIgnored private var job: Task<Void, Never>?
    /// The end came into sight while something loaded.
    @ObservationIgnored private var wanted = false

    init(
        batch: Int, ids: @escaping @MainActor () async throws -> [String], cards: @escaping @MainActor ([String]) async throws -> [Item],
        beforeMore: @escaping @MainActor () async -> Void = {}
    ) {
        (self.batch, self.ids, self.cards, self.beforeMore) = (batch, ids, cards, beforeMore)
    }

    /// Ends when the fresh list is in; `first` runs before it is asked for.
    func refresh(after first: @escaping @MainActor () async -> Void = {}) async {
        job?.cancel()
        let job = Task {
            loading = true
            await first()
            await load(reset: true)
        }
        self.job = job
        await job.value
    }

    /// `item` came into sight; near the end the next page is fetched.
    func shown(_ item: Item) {
        guard items?.suffix(12).contains(where: { $0.id == item.id }) == true else { return }
        if loading { wanted = true } else { more() }
    }

    private func more() {
        guard error == nil, next < all.count else { return }
        job = Task {
            await beforeMore()
            await load(reset: false)
        }
    }

    func retry() {
        error = nil
        if refreshFailed || all.isEmpty { Task { await refresh() } } else { more() }
    }

    /// Reorders the ids not loaded yet: what is shown never moves.
    func reorderPending(_ order: ([String]) -> [String]) {
        if next < all.count { all = all[..<next] + order(Array(all[next...])) }
    }

    func remove(_ item: Item) { items?.removeAll { $0.id == item.id } }

    private func load(reset: Bool) async {
        if Task.isCancelled { return }
        loading = true
        error = nil
        do {
            if reset {
                let fresh = try await ids()
                try Task.checkCancellation()
                (all, next) = (fresh, 0)
            }
            // Batches the filter empties are skipped; three in a row end the list.
            var page: [Item] = []
            var empty = 0
            while next < all.count, page.isEmpty {
                let slice = Array(all[next...].prefix(batch))
                page = try await cards(slice)
                try Task.checkCancellation()
                next += slice.count
                if page.isEmpty {
                    empty += 1
                    if empty == 3 { next = all.count }
                }
            }
            let before = reset ? [] : items ?? []
            var known = Set(before.map(\.id))
            items = before + page.filter { known.insert($0.id).inserted }
            if reset { resets += 1 }
        } catch {
            // Cut off by a newer load, which has all this in hand.
            if Task.isCancelled { return }
            refreshFailed = reset
            self.error = error.friendly
        }
        if Task.isCancelled { return }
        loading = false
        if wanted {
            wanted = false
            more()
        }
    }
}

/// `pager`'s list with everything around it: waiting, failed, empty, and a failed refresh over the list it leaves standing.
struct Paged<Item: Identifiable & Sendable, List: View>: View where Item.ID == String {
    let pager: Pager<Item>
    let empty: String
    let symbol: String
    @ViewBuilder let list: ([Item]) -> List

    var body: some View {
        if let items = pager.items {
            list(items)
                .overlay { if items.isEmpty, !pager.loading { ContentUnavailableView(empty, systemImage: symbol) } }
                .safeAreaInset(edge: .bottom) { if let error = pager.error { RetryLine(message: error, retry: pager.retry) } }
        } else if let error = pager.error {
            Failed(message: error, retry: pager.retry).page()
        } else {
            Waiting().page()
        }
    }
}

private struct RetryLine: View {
    let message: String
    let retry: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.palette) private var p

    var body: some View {
        Button(action: retry) { Label(message, systemImage: "arrow.clockwise").font(.footnote.weight(.medium)).foregroundStyle(p.error) }
            .buttonStyle(.glass)
            .padding(.bottom, Space.md)
            .accessibilityHint("Tries again")
            .onChange(of: app.online) { if app.online { retry() } }
    }
}
