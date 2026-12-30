import Foundation
import SQLite3

/// A value a statement takes or gives.
protocol Column: Sendable {
    func bind(_ s: OpaquePointer, _ i: Int32)
    static func read(_ s: OpaquePointer, _ i: Int32) -> Self
}

extension Int: Column {
    func bind(_ s: OpaquePointer, _ i: Int32) { sqlite3_bind_int64(s, i, Int64(self)) }
    static func read(_ s: OpaquePointer, _ i: Int32) -> Int { Int(sqlite3_column_int64(s, i)) }
}

extension Bool: Column {
    func bind(_ s: OpaquePointer, _ i: Int32) { sqlite3_bind_int(s, i, self ? 1 : 0) }
    static func read(_ s: OpaquePointer, _ i: Int32) -> Bool { sqlite3_column_int(s, i) != 0 }
}

extension String: Column {
    // -1: SQLite copies the text, which is gone after the call.
    func bind(_ s: OpaquePointer, _ i: Int32) { sqlite3_bind_text(s, i, self, -1, unsafeBitCast(-1, to: sqlite3_destructor_type.self)) }
    static func read(_ s: OpaquePointer, _ i: Int32) -> String { sqlite3_column_text(s, i).map { String(cString: $0) } ?? "" }
}

/// One line of an answer, read column by column in the order asked for.
struct Row {
    fileprivate let statement: OpaquePointer
    private var column: Int32 = 0

    fileprivate init(_ s: OpaquePointer) { statement = s }

    mutating func next<T: Column>() -> T {
        defer { column += 1 }
        return T.read(statement, column)
    }
}

/// The system's SQLite with its statements kept ready. Used by one actor alone.
final class SQLite {
    private let db: OpaquePointer
    private var statements: [String: OpaquePointer] = [:]

    init(_ file: URL) throws {
        var db: OpaquePointer?
        guard sqlite3_open_v2(file.path(percentEncoded: false), &db, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_NOMUTEX, nil) == SQLITE_OK, let db else {
            sqlite3_close(db)
            throw CocoaError(.fileReadCorruptFile)
        }
        self.db = db
    }

    deinit {
        statements.values.forEach { sqlite3_finalize($0) }
        sqlite3_close(db)
    }

    /// Several statements without values.
    func script(_ sql: String) throws {
        guard sqlite3_exec(db, sql, nil, nil, nil) == SQLITE_OK else { throw CocoaError(.fileReadCorruptFile) }
    }

    /// The statements are the app's own: one that does not compile is a bug.
    private func ready(_ sql: String, _ values: [any Column]) -> OpaquePointer {
        let s = statements[sql] ?? {
            var new: OpaquePointer?
            sqlite3_prepare_v3(db, sql, -1, UInt32(SQLITE_PREPARE_PERSISTENT), &new, nil)
            guard let new else { fatalError("\(String(cString: sqlite3_errmsg(db))) in \(sql)") }
            statements[sql] = new
            return new
        }()
        for (i, v) in values.enumerated() { v.bind(s, Int32(i + 1)) }
        return s
    }

    /// How many rows it changed.
    @discardableResult
    func run(_ sql: String, _ values: any Column...) -> Int { run(sql, values) }

    @discardableResult
    func run(_ sql: String, _ values: [any Column]) -> Int {
        let s = ready(sql, values)
        defer { sqlite3_reset(s) }
        return sqlite3_step(s) == SQLITE_DONE ? Int(sqlite3_changes(db)) : 0
    }

    func rows<T>(_ sql: String, _ values: any Column..., read: (inout Row) -> T) -> [T] {
        let s = ready(sql, values)
        defer { sqlite3_reset(s) }
        var out: [T] = []
        while sqlite3_step(s) == SQLITE_ROW {
            var row = Row(s)
            out.append(read(&row))
        }
        return out
    }

    func first<T: Column>(_ sql: String, _ values: any Column...) -> T? {
        let s = ready(sql, values)
        defer { sqlite3_reset(s) }
        return sqlite3_step(s) == SQLITE_ROW && sqlite3_column_type(s, 0) != SQLITE_NULL ? T.read(s, 0) : nil
    }

    /// All or nothing, and one write to the disk.
    func together(_ work: () -> Void) {
        run("BEGIN IMMEDIATE")
        work()
        run("COMMIT")
    }
}
