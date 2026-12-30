import Foundation
import libxml2

/// The site's markup through the system's own parser, with the few selectors the app needs: tag, `.class`, `#id`, `[attr]`, `[attr=v]`,
/// `[attr^=v]`, these joined, a space for "inside", a comma for "or".
struct HTML {
    /// Owns the parsed tree, for as long as any node of it is held.
    private final class Document {
        let pointer: htmlDocPtr?

        init(_ text: String) {
            let bytes = Array(text.utf8)
            pointer = bytes.withUnsafeBytes {
                htmlReadMemory(
                    $0.bindMemory(to: CChar.self).baseAddress, Int32($0.count), nil, "UTF-8",
                    Int32(HTML_PARSE_RECOVER.rawValue | HTML_PARSE_NOERROR.rawValue | HTML_PARSE_NOWARNING.rawValue | HTML_PARSE_NONET.rawValue)
                )
            }
        }

        deinit { xmlFreeDoc(pointer) }
    }

    private let document: Document
    private let node: xmlNodePtr?

    init(_ text: String) {
        document = Document(text)
        node = document.pointer.flatMap { xmlDocGetRootElement($0) }
    }

    private init(_ document: Document, _ node: xmlNodePtr) {
        self.document = document
        self.node = node
    }

    private var isElement: Bool { node?.pointee.type == XML_ELEMENT_NODE }
    var tag: String { node.map { String(cString: $0.pointee.name) } ?? "" }

    private var children: [HTML] {
        guard let first = node?.pointee.children else { return [] }
        return sequence(first: first) { $0.pointee.next }.map { HTML(document, $0) }
    }

    func attr(_ name: String) -> String {
        guard isElement, let value = xmlGetProp(node, name.lowercased()) else { return "" }
        defer { free(value) }
        return String(cString: value)
    }

    var classes: [Substring] { attr("class").split(whereSeparator: \.isWhitespace) }

    func hasClass(_ name: String) -> Bool { classes.contains { $0 == name } }

    // MARK: Selecting

    private struct Simple {
        var tag = ""
        var id = ""
        var classes: [String] = []
        var attributes: [(name: String, prefix: Bool, value: String?)] = []

        init(_ s: Substring) {
            var rest = s
            while let mark = rest.first {
                if mark == "[" {
                    let inner = rest.dropFirst().prefix { $0 != "]" }
                    rest = rest.dropFirst(inner.count + 2)
                    let parts = inner.split(separator: "=", maxSplits: 1)
                    let starts = parts[0].hasSuffix("^")
                    attributes.append((parts[0].trimmingCharacters(in: ["^"]), starts, parts.count == 2 ? String(parts[1]) : nil))
                } else {
                    let named = mark == "." || mark == "#"
                    let name = rest.dropFirst(named ? 1 : 0).prefix { !".#[".contains($0) }
                    rest = rest.dropFirst(name.count + (named ? 1 : 0))
                    if mark == "." { classes.append(String(name)) } else if mark == "#" { id = String(name) } else { tag = String(name) }
                }
            }
        }

        func matches(_ e: HTML) -> Bool {
            (tag.isEmpty || e.tag == tag) && (id.isEmpty || e.attr("id") == id)
                && (classes.isEmpty || { own in classes.allSatisfy { c in own.contains { $0 == c } } }(e.classes))
                && attributes.allSatisfy { name, prefix, value in
                    guard xmlHasProp(e.node, name.lowercased()) != nil else { return false }
                    guard let value else { return true }
                    return prefix ? e.attr(name).hasPrefix(value) : e.attr(name) == value
                }
        }
    }

    private static func parse(_ selector: String) -> [[Simple]] {
        selector.split(separator: ",").map { $0.split(separator: " ").map(Simple.init) }
    }

    /// Itself and all inside it that match, in the page's order.
    func all(_ selector: String) -> [HTML] {
        var found: [HTML] = []
        _ = walk(Self.parse(selector)) {
            found.append($0)
            return true
        }
        return found
    }

    func first(_ selector: String) -> HTML? {
        var found: HTML?
        _ = walk(Self.parse(selector)) {
            found = $0
            return false
        }
        return found
    }

    /// `visit` answers whether to go on.
    private func walk(_ any: [[Simple]], _ visit: (HTML) -> Bool) -> Bool {
        guard isElement else { return true }
        if any.contains(where: matches), !visit(self) { return false }
        return children.allSatisfy { $0.walk(any, visit) }
    }

    private func matches(_ path: [Simple]) -> Bool {
        guard path.last!.matches(self) else { return false }
        var left = path.dropLast()
        var up = parent
        while let wanted = left.last, let e = up {
            if wanted.matches(e) { left.removeLast() }
            up = e.parent
        }
        return left.isEmpty
    }

    private var parent: HTML? {
        guard let p = node?.pointee.parent, p.pointee.type == XML_ELEMENT_NODE else { return nil }
        return HTML(document, p)
    }

    func closest(_ selector: String) -> HTML? {
        let path = Self.parse(selector)
        return sequence(first: self) { $0.parent }.first { e in path.contains(where: e.matches) }
    }

    // MARK: Text

    private static let blocks: Set<String> = [
        "address", "article", "aside", "blockquote", "br", "dd", "div", "dl", "dt", "fieldset", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6",
        "header", "hr", "li", "main", "nav", "ol", "option", "p", "pre", "section", "table", "td", "th", "tr", "ul",
    ]

    private func collect(into out: inout String, spaced: Bool, _ instead: (HTML) -> String?) {
        switch node?.pointee.type {
        case XML_TEXT_NODE:
            if let content = node!.pointee.content { out += String(cString: content) }
        case XML_ELEMENT_NODE:
            if let text = instead(self) {
                out += text
                return
            }
            // As a browser's page: scripts and styles are no text.
            if tag == "script" || tag == "style" { return }
            let apart = spaced && Self.blocks.contains(tag)
            if apart { out += " " }
            children.forEach { $0.collect(into: &out, spaced: spaced, instead) }
            if apart { out += " " }
        default: break
        }
    }

    /// Its text as written; `instead`: what stands for an element, nil for its own text.
    func wholeText(_ instead: (HTML) -> String? = { _ in nil }) -> String {
        var out = ""
        collect(into: &out, spaced: false, instead)
        return out
    }

    /// Its text on one line, as shown.
    func text(_ instead: (HTML) -> String?) -> String {
        var out = ""
        collect(into: &out, spaced: true, instead)
        return out.oneLine
    }

    var text: String { text { _ in nil } }

    /// Without what is inside its elements.
    var ownText: String { children.filter { $0.node?.pointee.type == XML_TEXT_NODE }.map { $0.wholeText() }.joined().oneLine }

    /// A script's source.
    var data: String {
        guard let node, let content = xmlNodeGetContent(node) else { return "" }
        defer { free(content) }
        return String(cString: content)
    }
}

/// All at once, as one page: the texts joined, the first attribute there is.
extension [HTML] {
    var text: String { map(\.text).filter { !$0.isEmpty }.joined(separator: " ") }

    func attr(_ name: String) -> String { lazy.map { $0.attr(name) }.first { !$0.isEmpty } ?? "" }

    /// Card markup carries some text entity-encoded twice.
    var label: String { text.unescaped }
}

extension String {
    var oneLine: String { split(whereSeparator: \.isWhitespace).joined(separator: " ") }

    var unescaped: String { contains("&") ? HTML(self.replacing("<", with: "&lt;")).text : self }

    func before(_ mark: String) -> String { range(of: mark).map { String(self[..<$0.lowerBound]) } ?? self }

    /// What follows `mark`; "" without one.
    func after(_ mark: String) -> String { range(of: mark).map { String(self[$0.upperBound...]) } ?? "" }

    func afterLast(_ mark: String) -> String { range(of: mark, options: .backwards).map { String(self[$0.upperBound...]) } ?? self }
}

/// A regular expression made once and used from any thread.
struct Pattern: Sendable {
    private let expression: NSRegularExpression

    init(_ pattern: String, _ options: NSRegularExpression.Options = []) {
        // The patterns are the app's own constants.
        expression = try! NSRegularExpression(pattern: pattern, options: options)
    }

    private func range(_ s: String) -> NSRange { NSRange(s.startIndex..., in: s) }

    /// The groups of the first match ([0] the whole).
    func first(in s: String) -> [String]? { expression.firstMatch(in: s, range: range(s)).map { groups($0, s) } }

    func all(in s: String) -> [[String]] { expression.matches(in: s, range: range(s)).map { groups($0, s) } }

    func replace(in s: String, with template: String = "") -> String {
        expression.stringByReplacingMatches(in: s, range: range(s), withTemplate: template)
    }

    func need(_ s: String, _ what: String) throws -> String { try Kit.need(first(in: s), what)[1] }

    private func groups(_ m: NSTextCheckingResult, _ s: String) -> [String] {
        (0..<m.numberOfRanges).map { Range(m.range(at: $0), in: s).map { String(s[$0]) } ?? "" }
    }
}
