// swift-tools-version: 6.2
import PackageDescription

// One module: its folders are the Android app's modules. Split up, every type would need `public` and a written-out initializer.
let package = Package(
    name: "Kit",
    platforms: [.iOS(.v26)],
    products: [.library(name: "Kit", targets: ["Kit"])],
    targets: [.target(name: "Kit", path: "Sources", linkerSettings: [.linkedLibrary("xml2"), .linkedLibrary("sqlite3")])],
    swiftLanguageModes: [.v6]
)
