// swift-tools-version: 6.2
import PackageDescription

// One module: its folders are the Android app's modules. Split up, every type would need `public` and a written-out initializer.
let package = Package(
    name: "Kit",
    platforms: [.iOS(.v18)],
    products: [.library(name: "Kit", targets: ["Kit"])],
    targets: [
        .target(name: "Kit", dependencies: ["Lame"], path: "Sources", linkerSettings: [.linkedLibrary("xml2"), .linkedLibrary("sqlite3")]),
        // LAME's encoder only: the site takes voice messages as MP3, which the system cannot write. The defines are what its config.h would hold.
        .target(
            name: "Lame", path: "Lame", exclude: ["README"], resources: [.copy("COPYING")],
            cSettings: [
                .define("STDC_HEADERS"), .define("HAVE_STDINT_H"), .define("HAVE_ERRNO_H"), .define("HAVE_FCNTL_H"), .define("ieee754_float32_t", to: "float"),
                .headerSearchPath("."), .unsafeFlags(["-w"]),
            ]
        ),
    ],
    swiftLanguageModes: [.v6]
)
