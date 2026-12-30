import Foundation

/// An answer of the site, which writes numbers now as numbers, now as text: each field is read as what it is asked for.
enum JSON: Sendable {
    case null
    case bool(Bool)
    case int(Int)
    case double(Double)
    case string(String)
    case array([JSON])
    case object([String: JSON])

    init(parsing text: String) throws {
        guard let value = try? JSONSerialization.jsonObject(with: Data(text.utf8), options: .fragmentsAllowed) else { throw SiteError.refused("Unexpected reply") }
        self.init(value)
    }

    private init(_ value: Any) {
        switch value {
        case let s as String: self = .string(s)
        case let a as [Any]: self = .array(a.map(JSON.init))
        case let o as [String: Any]: self = .object(o.mapValues(JSON.init))
        case let n as NSNumber:
            self = CFGetTypeID(n) == CFBooleanGetTypeID() ? .bool(n.boolValue) : CFNumberIsFloatType(n as CFNumber) ? .double(n.doubleValue) : .int(n.intValue)
        default: self = .null
        }
    }

    private var plain: Any {
        switch self {
        case .null: NSNull()
        case .bool(let b): b
        case .int(let i): i
        case .double(let d): d
        case .string(let s): s
        case .array(let a): a.map(\.plain)
        case .object(let o): o.mapValues(\.plain)
        }
    }

    var encoded: String { String(decoding: (try? JSONSerialization.data(withJSONObject: plain, options: .fragmentsAllowed)) ?? Data(), as: UTF8.self) }

    subscript(key: String) -> JSON { if case .object(let o) = self { o[key] ?? .null } else { .null } }

    func has(_ key: String) -> Bool { if case .object(let o) = self { o[key] != nil } else { false } }

    var string: String {
        switch self {
        case .string(let s): s
        case .int(let i): String(i)
        case .double(let d): String(d)
        case .bool(let b): String(b)
        default: ""
        }
    }

    var double: Double? {
        switch self {
        case .int(let i): Double(i)
        case .double(let d): d
        default: Double(string)
        }
    }

    var int: Int {
        switch self {
        case .int(let i): i
        case .bool(let b): b ? 1 : 0
        case .double(let d): Int(d)
        default: Int(string) ?? 0
        }
    }

    var array: [JSON] { if case .array(let a) = self { a } else { [] } }

    var object: [String: JSON] { if case .object(let o) = self { o } else { [:] } }

    /// `complete` is the site's word for "done".
    @discardableResult
    func done() throws -> JSON {
        guard self["complete"].string == "1" else {
            let message = self["error_message"].string
            throw SiteError.refused(message.isEmpty ? "Not accepted" : message)
        }
        return self
    }

    /// `key` must be there.
    func need(_ key: String) throws -> JSON { has(key) ? self[key] : try must(nil, key.capitalized) }
}
