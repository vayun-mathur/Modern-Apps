// swift-tools-version: 6.0

import PackageDescription

let package = Package(
    name: "FindFamily",
    platforms: [
        .iOS(.v18),
    ],
    products: [
        .library(name: "FindFamily", targets: ["FindFamily"]),
    ],
    dependencies: [
        .package(path: "LocationCore"),
    ],
    targets: [
        .target(
            name: "FindFamily",
            dependencies: [
                .product(name: "FindFamilyLocationCore", package: "LocationCore"),
            ],
            path: "FindFamilyiOS",
            exclude: [
                "Info.plist",
                "FindFamily.entitlements",
                "Assets.xcassets",
                "Preview Content",
            ],
            swiftSettings: [
                .swiftLanguageMode(.v5),
            ]
        ),
        .testTarget(
            name: "FindFamilyTests",
            dependencies: ["FindFamily"],
            path: "Tests/FindFamilyTests"
        ),
    ]
)
