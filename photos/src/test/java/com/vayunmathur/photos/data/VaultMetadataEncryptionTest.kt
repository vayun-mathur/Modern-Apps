package com.vayunmathur.photos.data

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VaultMetadataEncryptionTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `vault encrypts photo filename at rest and refuses plaintext leak under wrong password`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, VaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val rightRepo = VaultRepository.get(context, "vault-secret-right")
            injectDb(rightRepo, db)

            val id = rightRepo.upsert(
                VaultPhoto(
                    name = "passport_scan_2026.jpg",
                    path = "/vault/1.enc",
                    thumbnailPath = "/vault/1_thumb.enc",
                    date = 1_000L,
                    width = 100,
                    height = 100,
                    dateModified = 1_000L,
                ),
            )

            // Raw stored row must hold AES-GCM ciphertext, never the plaintext filename.
            val rawStored = db.vaultPhotoDao().getByIdFlow(id).first()!!
            assertTrue(rawStored.name.startsWith("v1:"), "raw name should be encrypted: ${rawStored.name}")
            assertFalse(rawStored.name.contains("passport"), "raw name must not leak plaintext")

            // Correct password decrypts transparently.
            assertEquals("passport_scan_2026.jpg", rightRepo.getByIdFlow(id).first()?.name)

            // Wrong password cannot decrypt the filename.
            val wrongRepo = VaultRepository.get(context, "vault-secret-wrong")
            injectDb(wrongRepo, db)
            assertFalse(wrongRepo.getByIdFlow(id).first()?.name == "passport_scan_2026.jpg")

            // Legacy plaintext rows migrated from SQLCipher still read cleanly.
            val legacyId = db.vaultPhotoDao().upsert(
                VaultPhoto(
                    name = "legacy_sqlcipher_photo.jpg",
                    path = "/vault/2.enc",
                    thumbnailPath = "/vault/2_thumb.enc",
                    date = 2_000L,
                    width = 100,
                    height = 100,
                    dateModified = 2_000L,
                ),
            )
            assertEquals("legacy_sqlcipher_photo.jpg", rightRepo.getByIdFlow(legacyId).first()?.name)
        } finally {
            db.close()
        }
    }

    private fun injectDb(repo: VaultRepository, db: VaultDatabase) {
        var type: Class<*>? = repo.javaClass
        while (type != null) {
            for (field in type.declaredFields) {
                if (field.type == Lazy::class.java) {
                    field.isAccessible = true
                    field.set(repo, lazyOf(db))
                    return
                }
            }
            type = type.superclass
        }
        error("Could not inject VaultDatabase")
    }
}
