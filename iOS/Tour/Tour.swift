import XCTest

/// A walk through the app with the demo's made-up people, a picture of each screen into `shots` beside this file. It checks only that the way
/// goes on: what cannot be found is noted, and the walk continues. In parts, so that one stuck does not cost the others; the names keep their order.
@MainActor
final class Tour: XCTestCase {
    private let app = XCUIApplication()
    private let folder = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "shots")
    private var device: String { UIDevice.current.userInterfaceIdiom == .pad ? "iPad" : "iPhone" }
    private var count = 0

    func test0SignIn() {
        launch("login")
        shot("sign in")
        tap(app.textFields["Email"])
        app.typeText("demo@example.org")
        tap(app.secureTextFields["Password"])
        app.typeText("demo\n")
        // The system offers to save the password, over the app.
        let later = [app, XCUIApplication(bundleIdentifier: "com.apple.springboard")].map { $0.buttons["Not Now"].firstMatch }
        for _ in 0..<8 where !later.contains(where: \.exists) { wait(1) }
        later.first(where: \.exists)?.tap()
        find(app.navigationBars["Members"])
        shot("signed in")
        leave("without live messages")
    }

    func test1Members() {
        count = 10
        launch("yes")
        allow()
        // The boosted lead the list.
        let first = member("Ida")
        find(first)
        wait(3)
        shot("members")
        tap(first)
        find(app.buttons["Message"])
        wait(2)
        shot("card")
        tap(app.buttons["Profile"])
        wait(3)
        shot("profile")
        app.swipeUp()
        shot("profile, lower")
        back()
        inBar("Filters")
        wait(1)
        shot("filters")
        let asList = app.switches["Show as list"].switches.firstMatch
        for _ in 0..<4 where !asList.exists || !asList.isHittable { app.swipeUp() }
        tap(asList)
        tap(app.buttons["Apply"])
        wait(1)
        app.swipeUp()
        wait(1)
        shot("members as a list, scrolled")
        app.swipeDown()
        inBar("Visits")
        wait(2)
        shot("visits")
        back()

        tab("Map")
        wait(8)
        shot("map")
    }

    func test2Chats() {
        count = 30
        launch("yes")
        allow()
        tab("Chats")
        wait(2)
        shot("chats")
        let chat = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Emil'")).firstMatch
        find(chat)
        chat.press(forDuration: 1.2)
        wait(1)
        shot("chat preview")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.12)).tap()
        wait(1)
        shot("after the preview")
        if !app.buttons["Attach"].exists { tap(chat) }
        wait(3)
        shot("chat")
        app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: app.frame.width * 0.75, dy: 8)).tap()
        wait(2)
        shot("chat, status bar tapped")
        let box = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        // From further up, and on the rim beside the text: the keyboard comes, and with the message its place at the end.
        app.swipeDown()
        wait(1)
        box.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: 0.5)).withOffset(CGVector(dx: -8, dy: 0)).tap()
        wait(2)
        shot("writing, keyboard \(app.keyboards.firstMatch.exists ? "up" : "missing")")
        app.typeText("On my way")
        app.swipeDown()
        tap(app.buttons["Send"])
        wait(2)
        let mine = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'On my way'")).firstMatch
        shot("sent, \(mine.exists && mine.isHittable ? "in view" : "out of view")")
        tap(app.buttons["Attach"])
        wait(1)
        shot("plus menu")
        tap(app.buttons["Smileys"])
        wait(1)
        shot("smileys")
        // Left with the chat open, and back: it stands as it stood.
        tap(app.buttons["Attach"])
        tap(app.buttons["Smileys"])
        shot("chat, before leaving")
        let before = process
        XCUIDevice.shared.press(.home)
        wait(10)
        app.activate()
        wait(4)
        // Ended while away, it would start anew here: another picture altogether.
        shot("chat, back in the app, \(process == before ? "same process" : "started anew")")
        wait(4)
        shot("chat, back a while")
        XCUIDevice.shared.orientation = .landscapeLeft
        wait(2)
        shot("chat, sideways")
        wait(4)
        shot("chat, sideways a while")
        if device == "iPhone" { back() }
        wait(1)
        shot("chats, sideways")
        XCUIDevice.shared.orientation = .portrait
        wait(2)
        // Read by now: a preview with more than one message.
        row("Emil")?.press(forDuration: 1.2)
        wait(2)
        shot("chat preview, longer")
        // Below the camera's island: a tap on that never reaches the app.
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1)).tap()
        wait(2)
        // Its photos and videos: all, one, the one before it, saved.
        media("Emil")
        shot("chat media")
        tap(app.buttons.matching(identifier: "Photo").firstMatch)
        wait(3)
        shot("chat photo")
        app.swipeRight()
        wait(3)
        tap(app.buttons["Save to Photos"])
        wait(2)
        shot("chat video, saving")
        allow()
        wait(2)
        shot("chat video, saved")
        // Thrown away: down, up, and from the left edge. A little way only, it comes back.
        pull(CGVector(dx: 0.5, dy: 0.4), CGVector(dx: 0.5, dy: 0.45), away: false)
        pull(CGVector(dx: 0.5, dy: 0.35), CGVector(dx: 0.5, dy: 0.8), away: true)
        shot("chat media, video thrown away")
        for (from, to) in [(CGVector(dx: 0.5, dy: 0.7), CGVector(dx: 0.5, dy: 0.2)), (CGVector(dx: 0.01, dy: 0.5), CGVector(dx: 0.8, dy: 0.5))] {
            tap(app.buttons.matching(identifier: "Photo").firstMatch)
            wait(2)
            pull(from, to, away: true)
        }
        tap(app.buttons["Close"].firstMatch)
        if device == "iPhone" { back() }
        // The first two pages before the cache hold none: found further back.
        media("Anna")
        wait(2)
        shot("chat media, further back")
    }

    func test3Videos() {
        count = 60
        // Dark on the iPad: with the iPhone's, the news card is seen on both grounds.
        launch("yes", theme: device == "iPad" ? "Dark (colorful)" : "Light (colorful)")
        allow()
        tab("Videos")
        wait(3)
        shot("videos")
        tap(member("Bread, step by step"))
        wait(4)
        shot("video")
        tap(app.buttons["5 of 5"])
        tap(app.buttons["Rate"])
        // The line slides in first.
        wait(1)
        shot("video, rated")
        wait(5)
        if app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Rated'")).firstMatch.exists { XCTFail("\"Rated\" stays") }
        XCUIDevice.shared.orientation = .landscapeLeft
        wait(2)
        shot("video, sideways")
        XCUIDevice.shared.orientation = .portrait
        // The demo's one message comes with the second look for news, two minutes after the start: its card drops in.
        // It stays 4.5 seconds, less than a slow Mac takes to find it and then take the picture: one is taken before each look.
        let card = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'coming along'")).firstMatch
        let until = Date.now + 150
        var picture = XCUIScreen.main.screenshot()
        while !card.exists, Date.now < until {
            wait(1)
            picture = XCUIScreen.main.screenshot()
        }
        shot("news", picture)
        let gone = Date.now + 20
        while card.exists, Date.now < gone { wait(1) }
        wait(1)
        shot("news, after")
    }

    func test4Settings() {
        count = 70
        launch("yes")
        allow()
        tab("Settings")
        wait(2)
        shot("settings")
        for page in ["Edit profile", "Media", "Location", "Blocklist", "Theme", "Live messages", "Site settings", "Storage", "Delete account"] {
            let link = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", page)).firstMatch
            for _ in 0..<4 where !link.isHittable { app.swipeUp(velocity: .slow) }
            tap(link)
            wait(2)
            shot(page.lowercased())
            if page == "Live messages" {
                tap(app.buttons["Both"])
                let allowed = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow While Using App"]
                if allowed.waitForExistence(timeout: 5) { allowed.tap() }
                wait(1)
                shot("live messages, both")
            }
            if page == "Theme" { tap(app.buttons["Dark (AMOLED)"]) }
            back()
        }
        shot("settings, dark")
        leave("with live messages")
        app.activate()
        wait(2)
        tab("Members")
        wait(2)
        shot("members, dark")
        XCUIDevice.shared.orientation = .landscapeLeft
        wait(2)
        shot("members, sideways")
        XCUIDevice.shared.orientation = .portrait
        // Very large text: every row still one line.
        app.terminate()
        launch("yes", text: "UICTContentSizeCategoryAccessibilityL")
        allow()
        tab("Settings")
        wait(1)
        shot("settings, large text")
        wait(2)
        shot("settings, large text gliding")
        app.swipeUp()
        wait(1)
        shot("settings, large text lower")
    }

    // MARK: Steps

    /// A chat's row: the open chat beside it, or left out of the window, names its member too.
    private func row(_ name: String) -> XCUIElement? {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", name)).allElementsBoundByIndex.first { (0...20).contains($0.frame.minX) }
    }

    private func media(_ name: String) {
        row(name)?.tap()
        wait(2)
        tap(app.buttons["More"].firstMatch)
        tap(app.buttons["Media"].firstMatch)
        wait(2)
    }

    /// A photo or video over everything, dragged: gone with that, or still there.
    private func pull(_ from: CGVector, _ to: CGVector, away: Bool, line: UInt = #line) {
        app.coordinate(withNormalizedOffset: from).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: to), withVelocity: .default, thenHoldForDuration: 0.3)
        wait(2)
        if app.buttons["Save to Photos"].exists == away { XCTFail(away ? "Not thrown away" : "Thrown away by a little", line: line) }
    }

    private func launch(_ demo: String, theme: String? = nil, text: String? = nil) {
        XCUIDevice.shared.orientation = .portrait
        app.launchArguments = ["-demo", demo] + (theme.map { ["-theme", $0] } ?? []) + (text.map { ["-UIPreferredContentSizeCategoryName", $0] } ?? [])
        app.launch()
    }

    /// The system's question about notifications or photos.
    private func allow() {
        let button = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"].firstMatch
        if button.waitForExistence(timeout: 6) { button.tap() }
    }

    /// Out of sight for longer than iOS leaves an app awake by itself: whether it still runs.
    private func leave(_ how: String) {
        XCUIDevice.shared.press(.home)
        wait(45)
        shot("left \(how), \(app.state == .runningBackground ? "awake" : app.state == .runningBackgroundSuspended ? "asleep" : "ended")")
    }

    /// The run loop goes on: without it `app.state` stays what it was.
    private func wait(_ seconds: Double) { RunLoop.current.run(until: .now + seconds) }

    private var process: Substring? { app.debugDescription.firstMatch(of: #/pid: (\d+)/#)?.1 }

    private func member(_ name: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch }

    @discardableResult
    private func find(_ element: XCUIElement, for seconds: Double = 10, line: UInt = #line) -> Bool {
        if element.waitForExistence(timeout: seconds) { return true }
        shot("not found, line \(line)")
        XCTFail("Not found: \(element)", line: line)
        return false
    }

    private func tap(_ element: XCUIElement, line: UInt = #line) {
        guard find(element, line: line) else { return }
        // On a page beside this one: a tap there would end the test.
        if element.frame.maxX <= 0 || element.frame.minX >= app.frame.maxX { return XCTFail("Out of the window: \(element)", line: line) }
        element.tap()
    }

    private func tab(_ name: String, line: UInt = #line) {
        let bar = app.tabBars.buttons[name]
        // Away in a chat the app opened again, or shrunk while a page was read: it grows again on the way up.
        for _ in 0..<3 where !bar.exists && !app.buttons[name].exists {
            if app.buttons["Attach"].exists { back() } else { app.swipeDown() }
            wait(1)
        }
        tap(bar.exists ? bar : app.buttons[name].firstMatch, line: line)
    }

    /// A narrow bar keeps some of its buttons in a menu.
    private func inBar(_ name: String, line: UInt = #line) {
        if !app.buttons[name].waitForExistence(timeout: 3) { tap(app.navigationBars.buttons["More"], line: line) }
        tap(app.buttons[name], line: line)
    }

    /// The bar's first button.
    private func back(line: UInt = #line) { tap(app.navigationBars.buttons.firstMatch, line: line) }

    private func shot(_ name: String, _ picture: XCUIScreenshot = XCUIScreen.main.screenshot()) {
        count += 1
        let number = count < 10 ? "0\(count)" : "\(count)"
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? picture.pngRepresentation.write(to: folder.appending(path: "\(device) \(number) \(name).png"))
    }
}
