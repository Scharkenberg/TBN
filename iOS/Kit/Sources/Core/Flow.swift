import Foundation
import Synchronization

/// News for any number of listeners; one made with a value also keeps the last, and gives it to each new listener first.
final class Flow<T: Sendable>: Sendable {
    private struct State {
        var value: T?
        var listeners: [UUID: AsyncStream<T>.Continuation] = [:]
    }

    private let keeps: Bool
    private let state: Mutex<State>

    init() {
        keeps = false
        state = Mutex(State())
    }

    init(_ value: T) {
        keeps = true
        state = Mutex(State(value: value))
    }

    func send(_ value: T) {
        let listeners = state.withLock {
            if keeps { $0.value = value }
            return Array($0.listeners.values)
        }
        listeners.forEach { $0.yield(value) }
    }

    /// From now until the listening task ends; of a kept value only the newest matters.
    var stream: AsyncStream<T> {
        let (stream, continuation) = AsyncStream.makeStream(of: T.self, bufferingPolicy: .bufferingNewest(keeps ? 1 : 32))
        let id = UUID()
        continuation.onTermination = { [weak self] _ in self?.state.withLock { _ = $0.listeners.removeValue(forKey: id) } }
        state.withLock {
            $0.listeners[id] = continuation
            if let value = $0.value { continuation.yield(value) }
        }
        return stream
    }
}

extension Flow {
    /// Of one made with a value: what it holds now.
    var value: T { state.withLock { $0.value! } }

    /// Whether a value that `passes` comes in time; the first `skipped` do not count.
    func first(within limit: Duration, skipping skipped: Int = 0, _ passes: @escaping @Sendable (T) -> Bool) async -> Bool {
        await withTaskGroup(of: Bool.self) { group in
            group.addTask {
                for await value in self.stream.dropFirst(skipped) where passes(value) { return true }
                return false
            }
            group.addTask {
                try? await Task.sleep(for: limit)
                return false
            }
            defer { group.cancelAll() }
            return await group.next()!
        }
    }
}

/// One at a time across suspensions, in the order asked for.
final class Turn: Sendable {
    private struct State {
        var busy = false
        var waiting: [CheckedContinuation<Void, Never>] = []
    }

    private let state = Mutex(State())

    /// `work` runs where it is asked for.
    nonisolated(nonsending) func run<T>(_ work: nonisolated(nonsending) () async throws -> T) async rethrows -> T {
        await withCheckedContinuation { c in
            let free = state.withLock {
                guard $0.busy else { $0.busy = true; return true }
                $0.waiting.append(c)
                return false
            }
            if free { c.resume() }
        }
        defer {
            let next = state.withLock {
                if $0.waiting.isEmpty { $0.busy = false }
                return $0.waiting.isEmpty ? nil : $0.waiting.removeFirst()
            }
            next?.resume()
        }
        return try await work()
    }
}

/// What `task` answers, when in time; it goes on either way.
func answer<T: Sendable>(of task: Task<T, any Error>, within limit: Duration) async -> T? {
    let done = Flow(false)
    Task {
        _ = try? await task.value
        done.send(true)
    }
    guard await done.first(within: limit, { $0 }) else { return nil }
    return try? await task.value
}
