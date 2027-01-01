# TwoBalloons

An unofficial app for [theblowers.com](https://www.theblowers.com), for Android phones and tablets, and soon for iPhone and iPad.

It does what the website does, but as a real app: it opens at once, scrolls smoothly, and doesn't eat your battery or your data. No ads, no tracking.

You need an account on the site, so you must be an adult. The app isn't made or supported by the people behind the site.

**Contents:** [Using the app](#using-the-app) · [For developers](#for-developers)

---

# Using the app

## What you need

| | |
|---|---|
| **Android** | Android 7.0 or newer. The map needs OpenGL ES 3.0, which nearly every phone has. |
| **iPhone and iPad** | iOS or iPadOS 18 or newer. It looks best on 26 and up. This version builds, but nobody has used it on a real device yet. |
| **Account** | One you already have. Sign up and buy Premium on the website; the app can't do either. |

## Getting it

There is no Play Store or App Store version.

**Android:** get an APK from a build under [Actions](../../actions) (you have to be signed in to GitHub), or build it yourself. Nearly every phone from the last few years wants the `arm64-v8a` file. Android will ask you to allow the installation.

If the phone refuses to install it over an older copy, the two were signed with different keys. You then have to remove the old one first. That clears the app's settings and the chats saved on the phone; your account stays as it is.

**iPhone and iPad:** the build is an unsigned IPA. You sign it with your own Apple account, using Sideloadly or AltStore for example. With a free account it runs for seven days at a time.

## The five tabs

### Members

People near you, as a grid or a list.

- Choose between Suggested, Online, Active, New, All and Favorites at the top.
- Filter by city, name, age, what someone is looking for, and whether they host or visit.
- Tap someone for a small card with their photos and a few lines about them. **A card never counts as a visit.**
- Hold a tile for the menu: message, favorite, flash, show on the map, report, block.
- Pull down to refresh. The app updates your location first, so the distances are right.

### Map

The same people, on a map. Where many are close together you see their number: tap it to zoom in. Tap a face for the card. The filters from Members work here too.

If you'd rather not share where you are, hold a spot on the map and set that as your location.

### Chats

- **Swipe a chat** right to pin it, left to delete it.
- **Hold a chat** to read the last messages without opening it. The other person doesn't see that you looked.
- One tick means sent, two mean read.

In a chat, the plus button has everything else you can send: photos and videos, voice messages, smileys, quick replies, your location, or a request for a webcam chat. (Only the request. The site has no video calls any more.) Photos and videos can be sent as view once.

Swipe a message to reply to it. Hold it to react, copy, translate, save or delete.

Tap a photo or video, then swipe through the others in that chat. Swipe it up or down to close it. To see them all at once, pick Media in the menu at the top of the chat. View-once photos and videos are never part of the swiping: they only open when you tap them.

If a message can't be sent, it stays there and you can try again.

### Videos

Members' videos, newest or best rated first. Search them, hide the ones you've already seen, rate them, leave a comment. On Android 8 and newer, a video keeps playing in a small window when you leave the app.

### Settings

What people ask about most:

| Setting | What it does |
|---|---|
| **Available now** | Tells others you're up for meeting now. There's also a button for it in Android's quick settings. |
| **Invisible** | Hides that you're online. |
| **Show my visits** | Off at first, so people don't see that you opened their profile. Turn it on if you want them to. |
| **Discreet mode** | Blurs people's pictures everywhere. Notifications make no sound and show no names. |
| **Location** | Use the phone's location or a fixed one, and show it as precise, approximate or not at all. |
| **App lock** | A PIN, or your phone's own lock or fingerprint. |
| **Live messages** | Keeps the app connected after you leave it, so messages arrive right away. On the iPhone and iPad this is an experiment and costs a lot of battery. |
| **Push from the site** | Android only. Lets the site wake the app when something is new. Experimental. |
| **Theme** | Six looks, light and dark, including pure black for OLED screens. |
| **Effects** | Turns animations off if you don't like them. |
| **Storage** | Shows what the app keeps on your phone, and clears it. |

## Notifications

On Android, the app normally checks for news every 15 minutes, and a few extra times just after you leave it. If that's too slow for you, turn on **Live messages**.

On the iPhone and iPad, the system decides when the app may check, and that can take hours. **Live messages** gets around this: it keeps the app awake with your location, with silent audio, or with both. It's experimental and hard on the battery. The app doesn't send your location while it's in the background.

You can answer or mark a message as read from the notification. On Android 11 and newer, a chat can also float over other apps as a bubble.

## Your privacy

- The app talks to the site, and to the services the site itself uses for things like map tiles. It has no server of its own and collects nothing. Push from the site also goes through Google, but only if you turn it on.
- Your chats are saved on the phone so they open quickly. Signing out removes them.
- Your location is sent only while you use the app, and never if you hide it or set a fixed one.
- The app is left out of Android's backups.

---

# For developers

## In short

The site has no public API. The app makes the same requests the website makes in a browser and turns the answers, partly JSON and partly HTML, into plain data. The screens never see any of that. There is no web view.

```
Android/    Kotlin and Jetpack Compose
iOS/        Swift and SwiftUI, built after the Android app
.github/    one build for each, started by hand
```

Android is the finished one and the reference. The iOS app follows it file by file where that makes sense, so you can put the two side by side.

## Android

| | |
|---|---|
| Android versions | 7.0 (API 24) and up, built for API 37 |
| Language | Kotlin 2.5, Java 21 toolchain |
| Interface | Jetpack Compose |
| Network | OkHttp, jsoup, kotlinx.serialization |
| Chat storage | Room |
| Pictures, video, map | Coil 3, Media3, MapLibre |
| Background checks | WorkManager |
| Voice messages | LAME, because the site only takes MP3 |

Exact versions are in [`libs.versions.toml`](Android/gradle/libs.versions.toml).

### Modules

```
:core       the models, and the interfaces the screens use
:site       everything that knows the site: login, requests, parsing, the socket
:design     colors, sizes, motion and the shared components
:feature:*  members, profile, chat, map, videos, account, and what they share
:app        navigation, notifications, background work; puts it all together
```

Features don't know each other and don't know about HTTP or HTML. If the site changes its markup, the fix belongs in `:site` and nowhere else. `:core` and `:site` are plain Kotlin and run without a phone.

### How it works

**Starting.** The app draws the last members and chats from the phone, then checks the login behind them. You never look at an empty screen while a request runs.

**Lists.** The site answers a search with a list of ids and hands out the cards in batches. The app does the same and only asks for cards you're about to see.

**Chats.** The database is what the screen shows. The network writes into it and the screen follows. When something new happens, only that chat is read again, about 1 KB, instead of the whole list.

**Live updates.** While the app is open it holds one websocket for messages, typing and read ticks. In the background the socket closes, unless Live messages is on.

**Location.** Always a fresh fix, never an old one. A good one is sent at once, otherwise the best after four seconds; if GPS finds a better one within 30 seconds, that follows. When you just open the app and haven't moved, the search ends with the first one, to save battery. The last six attempts are listed under Settings → Location, which helps when someone says it doesn't work.

**Pictures.** Loaded at the size they're shown. Every cache has a fixed limit.

### Building

You need JDK 21 and the Android SDK. Put its path into `Android/local.properties` as `sdk.dir=…`, then:

```
cd Android
./gradlew assembleRelease    # the app
./gradlew assembleDemo       # made-up people, no network, installs beside the real app
```

The demo is the best place to start. You can tap anything without bothering a real person.

`:site` also has a small command line tool that reads from the live site and prints what it understood. It's the quickest way to see whether the site has changed something. It takes `tbn.email` and `tbn.password` from `local.properties`, which git ignores.

```
./gradlew :site:run --args="login"
./gradlew :site:run --args="members,map,videos"
```

## iOS and iPadOS

| | |
|---|---|
| Versions | iOS and iPadOS 18 and up, built with Xcode 27.2. What needs iOS 26 or 27 is in `Design/Modern.swift`, next to what older versions get instead |
| Language | Swift 6 with strict concurrency |
| Interface | SwiftUI, with UIKit where SwiftUI falls short |
| Everything else | Apple's own frameworks; LAME is the only outside code |

**It hasn't been used on a real device yet.** All of it was written without a Mac, so expect rough edges until this line is gone.

The app's code is in the package `iOS/Kit`, in the same layers as on Android. Widgets, the share sheet and the Control Center button are in `iOS/Extensions`. The Xcode project isn't in git; [XcodeGen](https://github.com/yonaskolb/XcodeGen) makes it:

```
cd iOS
xcodegen
open TwoBalloons.xcodeproj
```

In the simulator, the launch argument `-demo yes` gives you made-up people and no requests to the site, like the demo on Android. `iOS/Tour` walks through that demo and takes a picture of every screen; on GitHub, choose **demo** when you start the iOS build and you get them all on one page.

iOS doesn't let an app keep a connection open in the background, so news arrives whenever the system lets the app check. Live messages (`App/StayAwake.swift`) works around that by following the location or playing silence. Then only the socket and a check every 10 minutes keep running; every loop that belongs to a screen stops when the app leaves the front.

## Builds on GitHub

Under **Actions**, pick **Android** or **iOS** and press **Run workflow**. Nothing is built on a push. The files stay there for 14 days.

Android builds get a new signing key every time unless the repository has a secret called `ANDROID_KEYSTORE_BASE64`. The comment in [`android.yml`](.github/workflows/android.yml) says how to make one.

## The rules we work by

1. **Native or not at all.** No web views, and no sending people to the browser for something the app should do.
2. **Small.** Fewer libraries, fewer layers, fewer lines. Code gets shared once two places need it, not before.
3. **Easy on the battery.** An idle screen draws nothing. Every timer needs a reason, and those that exist are listed in the plan.
4. **Easy on the data.** Ask for what changed, not for everything again.
5. **Nothing jumps or flickers.** What's on screen stays until something better is ready to replace it.
6. **Say what went wrong.** One short line in plain words, and a way to try again where that helps.
7. **Don't guard against what can't happen.** If the site's answer makes no sense, that's an error and the screen says so. Guessing only hides it.
8. **One of each.** One button, one dialog, one way to send a location.
9. **Works for everyone.** Readable contrast, large text, screen readers, targets big enough to hit.
10. **Old phones count.** If it stutters on Android 7, it isn't done.

There is no test suite. Changes are tried in the demo, and the site's answers are checked with the command line tool.

### Please don't

- Commit a password, a cookie or a saved page from the site. Saved pages have other people's data in them; keep them in `Android/captures`, which git ignores.
- Test on real members. Every message, visit and flash reaches an actual person.

The details, the requests and the reasons behind the decisions are in [`Android/PLAN.md`](Android/PLAN.md) and [`iOS/PLAN.md`](iOS/PLAN.md).

## Credits

Voice messages are encoded with [LAME](https://lame.sourceforge.io) 3.100, under the LGPL. The map is drawn by [MapLibre](https://maplibre.org).
