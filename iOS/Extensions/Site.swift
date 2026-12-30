import Foundation

/// The site as the app's member has it, from outside the app. Asking for it does not show the member as online.
func signedInSite() async throws -> Site {
    let site = Site(cookies: Shared.cookies, defaults: Shared.defaults) { _, _ in }
    guard site.cachedUid(), try await site.resume(active: false) else { throw SiteError.expired }
    return site
}
