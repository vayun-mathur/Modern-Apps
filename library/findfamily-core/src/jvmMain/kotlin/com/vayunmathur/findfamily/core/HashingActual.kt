package com.vayunmathur.findfamily.core
import java.security.MessageDigest
actual object Sha256 { actual fun digest(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data) }
