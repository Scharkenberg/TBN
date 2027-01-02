# TwoBalloons for iOS and iPadOS: plan

Written by the reviewing session on 30 Dec 2026 for the implementing session. The owner's words: "An iOS/iPadOS version of the
app. Same principles, constraints, priorities, aims, scope as the current android app. Native, modern, extremely fast, fluid,
lightweight, extremely energy-efficient and resource-efficient, fully featured and making use of all current platform
features." And: "I just need the code itself: written, improved, adversarially reviewed, corrected, refined, streamlined,
consolidated, verified using the latest developer knowledge base."

## What is given

- The specification is the Android app: `../Android/PLAN.md` (feature table), its code (`:core`, `:site`, `:design`, the
  features, `:app`) and `../Android/captures` (the site's pages and scripts). Same features, same behaviour, same wording in
  the UI (English), same six palettes. Where the platforms differ, the iOS way wins (see "Platform").
- Every standing rule of the Android project holds: lean code, no overengineering, no defensive code, no test suites, no
  wordy comments; credentials never in code, chat or git; no write on the owner's account is executed while developing; the
  Edge 158 / Windows user agent on every request to the site; local commits only, no push, no remote.
- There is no Mac here. Nothing can be built or run until the owner sets up a GitHub macOS runner later. So the code must be
  right by reading: every API checked against Apple's current documentation before it is used (look it up, do not trust
  memory for anything newer than iOS 17), Swift 6 concurrency rules followed by hand, and each phase reread adversarially
  before its commit. Say in every report that it is not compiled.

## Decisions

- **Targets:** iOS and iPadOS 18 and later, built with the iOS 27 SDK (newer features and their fallbacks: `Design/Modern.swift`), one universal app, all orientations, multiple windows on iPad. Swift 6 language
  mode, strict concurrency, UI code on the main actor by default. SwiftUI throughout; UIKit only where SwiftUI has no
  equal (the map's clustering, the text view of the composer if `TextEditor` falls short, picture-in-picture).
- **Identity:** name TwoBalloons, bundle id `dev.Scharkenberg.TB`, version 0.1.0.
- **Dependencies:** none from third parties. System libraries do the work: `URLSession`, `libxml2` (HTML), `SQLite3`,
  `CryptoKit`, `ImageIO`, `AVFoundation`, `MapKit`, `CoreLocation`, `LocalAuthentication`, `BackgroundTasks`,
  `UserNotifications`, `AppIntents`, `WidgetKit`. The one exception is the MP3 encoder for voice messages: the same LAME
  sources the Android app vendors, as a C target, unless the site's upload script (`captures`) shows it takes AAC/M4A, in
  which case `AVAudioRecorder` alone does it.
- **HTML:** a thin Swift wrapper over libxml2's HTML parser with the few selectors the Android parsers use (tag, class,
  attribute, descendant, first/all, text, attribute value). No SwiftSoup.
- **Chat cache:** SQLite directly (WAL), one small wrapper with prepared statements and an `AsyncStream` per watched query.
  The schema follows `ChatDb` v13. No SwiftData, no Core Data.
- **Pictures:** one small pipeline: `URLSession` with a capped `URLCache` on disk, ImageIO downsampling to the shown size off
  the main actor, `NSCache` in memory, the cache key being the URL's path as on Android, a low-resolution placeholder from
  memory when the same path is already held. Discreet mode as on Android (tiny picture, blurred).
- **Video:** `AVPlayer`, system picture-in-picture, watch time reported as on Android.
- **Map:** MapKit, not MapLibre: no native library to ship, the system's own tiles and look. `MKMapView` behind a
  representable for clustering and thousands of markers, avatars drawn into annotation views with reuse.
- **Network:** one `URLSession` for the site (HTTP/2 or 3), cookies in a file-protected store inside the app's container,
  CSRF and the proof of work as in `Session.kt`, right of way for chat requests over media as in `RightOfWay`. The live
  connection is `URLSessionWebSocketTask` speaking the same engine.io frames as `Socket.kt`, held only while a scene is
  active.
- **State:** `@Observable` models owned by the scene, `async`/`await` and `AsyncStream`; no Combine, no third-party
  architecture. One model per screen, as the Android view models.

## Platform: where iOS does it its own way

- **Motion and materials** (`Design/Motion.swift`): one curve, one pop, one message spring; bubbles, cards and presses as on Android,
  the system's glass for bars and controls. New messages grow out of their sender's corner; chats glide to their new place.
- **Shell:** `TabView` with the same five tabs, the system's glass tab bar on iPhone, a tab bar at the top on iPad
  (no sidebar: five tabs need none); `NavigationStack` per tab, `NavigationSplitView` for Chats on wide windows (Settings is one form
  in its tab's stack).
- **Lists:** `refreshable` for pulls (location first, as on Android after Review 7), `searchable`, `swipeActions` for pin
  and delete, `contextMenu` with a preview for the chat peek and the member menu.
- **Member card:** the zoom navigation transition out of the tapped tile.
- **Voice messages:** recorded as PCM by `AVAudioRecorder`, made into the MP3 the site takes once whole (LAME's encoder as a C target);
  no audio tap (deprecated in iOS 27).
- **Media:** `PhotosPicker`, `ShareLink`, saving to Photos with add-only access.
- **App lock:** Face ID / Touch ID / passcode through LocalAuthentication, a privacy cover when the scene resigns active.
- **Location:** one fresh fix on demand with Core Location's async API, "when in use" only, precise or approximate as
  granted; the same rules and the same attempt log as Android after Review 7.
- **Notifications:** local notifications built from the same check as Android's `checkAndNotify`: per chat, grouped by
  thread identifier, with Reply (text input) and Mark read actions, the sender's picture attached at the right edge (in the
  app icon's place it would take the paid membership), discreet
  mode showing only the kind. In the background iOS allows no held connection (unless Live messages keeps the app awake, `StayAwake`): `BGAppRefreshTask` runs the check when the
  system grants it, which is not prompt.
- **Real push:** the site's Firebase cannot push to this app. Prompt notifications on iOS need Apple's push service, which
  needs a paid Apple Developer membership and a sender of our own: the relay on the owner's VPS. Keep one entry point
  (`Notifier.check`) that runs the same check; the registration and the relay come when the owner has the membership.
- **System features:** App Intents (open a chat, set Available now, send the position), a Control Center control for
  Available now (Android's quick-settings tile), a widget with the unread count, Spotlight for chat partners, a share
  extension (Android's "Send to"), Handoff of an open chat between iPhone and iPad, keyboard shortcuts and pointer support
  on iPad, Dynamic Type to the largest sizes, VoiceOver labels and actions as Android's TalkBack ones, Reduce Motion in
  place of the Effects switch's system part.

- **Extensions:** they compile `Core` and `Site` themselves instead of linking `Kit`, whose app-only calls no extension may
  make. The session's cookies and a few flags are in the app group; installed without that group, the app still works and
  the extensions find nothing. The intents are in the app target, over the small public `Actions` of `Kit`.

## Layout

```
iOS/
  PLAN.md
  project.yml            the Xcode project, generated on the runner (XcodeGen); no .xcodeproj in git
  App/                   the target itself: its `main`, icon, Info.plist (generated)
  Extensions/            share extension, widget and control
  Tour/                  the walk through the demo (Site/Demo.swift, simulator only) and its page of pictures
  Kit/Package.swift      one local package, one module: split up, every type would need `public` and a written-out initializer
  Kit/Sources/Core       models (as :core)
  Kit/Sources/Site       session, parsing, endpoints, socket (as :site), one file per Android file
  Kit/Sources/Store      SQLite chat cache, preferences
  Kit/Sources/Design     palettes, tokens, components, picture pipeline, media viewer
  Kit/Sources/App        TwoBalloonsApp, scenes, shell, sync, notifications, intents: in the module, so that nothing needs `public`
  Kit/Sources/Features   Members, Map, Chat, Profile, Videos, Account
  Kit/Sources/LAME       only if MP3 is needed
```

File names follow the Android ones where the content does, so the two apps stay easy to compare.

## Phases

Each phase: write it whole, reread it against the Android source and Apple's documentation, fix, commit locally with a
message in the Android repo's style, report in a few lines (what is in, what was looked up, what is still open).

1. Core, Site, Store: the models, the whole site layer endpoint for endpoint, the chat cache. No UI.
2. Design and shell: palettes and tokens, the shared components, the picture pipeline, the app's entry, session start,
   login, the lock, tabs and navigation, the notice bar.
3. Members: grid and list, filters, the member card, Visits and Blocklist, location (sync, page, log).
4. Chats: list, thread, composer, sending and the outbox, media, voice messages, reactions, flashes, the live connection.
5. Profile, Videos, Albums, Settings and its pages, the forms.
6. Map.
7. Notifications and background refresh, App Intents, the control, the widget, Spotlight, the share extension, Handoff.
8. The reviewing session reviews everything adversarially; corrections; a workflow file for a macOS runner (generate the
   project, build unsigned) is added for the day the owner sets it up.
