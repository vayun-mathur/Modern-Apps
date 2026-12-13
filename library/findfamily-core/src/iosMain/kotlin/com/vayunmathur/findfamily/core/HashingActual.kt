package com.vayunmathur.findfamily.core
// iOS shell bridge lands with the XCFramework wiring (everysync CryptoIos pattern);
// the Swift shell keeps its conformance-tested InviteFingerprint until then.
actual object Sha256 { actual fun digest(data: ByteArray): ByteArray = throw UnsupportedOperationException("iOS SHA-256 shell bridge pending") }
