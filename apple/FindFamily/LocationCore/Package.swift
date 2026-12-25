// swift-tools-version: 6.0

import PackageDescription

let package = Package(
    name: "FindFamilyLocationCore",
    platforms: [
        .iOS(.v18),
        .macOS(.v14),
    ],
    products: [
        .library(name: "FindFamilyLocationCore", targets: ["FindFamilyLocationCore"]),
    ],
    targets: [
        .target(
            name: "FindFamilyLocationCore",
            path: "Sources/FindFamilyLocationCore"
        ),
        .testTarget(
            name: "FindFamilyLocationCoreTests",
            dependencies: ["FindFamilyLocationCore"],
            path: "Tests/FindFamilyLocationCoreTests"
        ),
    ]
)
