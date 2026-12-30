import Foundation

enum SiteError: Error, Equatable {
    case expired
    /// connection_needed with error_fields: only this call is rejected, not the session.
    case rejected
    /// `code`: the site's raw error value ("1" = not signed in).
    case refused(String, code: String = "")
}

func must<T>(_ value: T?, _ what: String) throws -> T {
    guard let value else { throw SiteError.refused("\(what) not available") }
    return value
}

extension Error {
    var friendly: String {
        switch self as any Error {
        case SiteError.expired: "Signed out"
        case SiteError.rejected: "Not available"
        case SiteError.refused(let message, _): message
        case is URLError: "No connection"
        default: "Something went wrong"
        }
    }

    /// The caller went away: nothing to say.
    var isCancellation: Bool { self is CancellationError || (self as? URLError)?.code == .cancelled }
}
