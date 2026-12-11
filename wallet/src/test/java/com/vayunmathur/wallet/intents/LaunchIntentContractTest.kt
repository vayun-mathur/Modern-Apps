package com.vayunmathur.wallet.intents

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LaunchIntentContractTest {
    @Test
    fun validAndInvalidPassIds() {
        assertTrue(LaunchIntentContract.isValidPassId("pass.org.maproj.boarding:ABC123"))
        assertFalse(LaunchIntentContract.isValidPassId(""))
        assertFalse(LaunchIntentContract.isValidPassId("   "))
        assertFalse(LaunchIntentContract.isValidPassId("a".repeat(257)))
        assertFalse(LaunchIntentContract.isValidPassId("pass:ABC\n123"))
        assertFalse(LaunchIntentContract.isValidPassId("pass:ABC\u0000"))
    }

    @Test
    fun contentAuthorityRejectsSelfFileProviderAndBlank() {
        assertFalse(LaunchIntentContract.isAllowedContentAuthority(null))
        assertFalse(LaunchIntentContract.isAllowedContentAuthority(""))
        assertFalse(LaunchIntentContract.isAllowedContentAuthority("   "))
        assertFalse(LaunchIntentContract.isAllowedContentAuthority(LaunchIntentContract.FILE_PROVIDER_AUTHORITY))
        assertTrue(LaunchIntentContract.isAllowedContentAuthority("com.android.externalstorage.documents"))
    }

    @Test
    fun fileUriRejectsProtectedDirectoriesAndAllowsExternalPaths() {
        val root = Files.createTempDirectory("wallet-intent-test").toFile()
        try {
            val filesDir = File(root, "files").apply { mkdirs() }.canonicalFile
            val dbDir = File(root, "databases").apply { mkdirs() }.canonicalFile
            val externalDir = File(root, "downloads").apply { mkdirs() }.canonicalFile
            val protectedDirs = listOf(filesDir, dbDir)

            assertFalse(LaunchIntentContract.isPathOutsideProtectedDirs(filesDir, protectedDirs))
            assertFalse(
                LaunchIntentContract.isPathOutsideProtectedDirs(File(filesDir, "passes/a.pkpass"), protectedDirs),
            )
            assertFalse(LaunchIntentContract.isPathOutsideProtectedDirs(File(dbDir, "wallet-db"), protectedDirs))
            assertTrue(LaunchIntentContract.isPathOutsideProtectedDirs(File(externalDir, "trip.pkpass"), protectedDirs))
            assertTrue(
                LaunchIntentContract.isPathOutsideProtectedDirs(
                    File(root, "files_other/trip.pkpass"),
                    protectedDirs,
                ),
            )
        } finally {
            root.deleteRecursively()
        }
    }
}
