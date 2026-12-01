package com.vayunmathur.web.platform

import android.content.Context
import android.os.Looper
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.web.data.WebDatabase
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Private tabs must not leave persisted traces in the shared Room stores:
 * site-data rows (Settings / site-data screen) and download records
 * (downloads list) are visible from normal browsing after the private tab
 * is gone. History, favicons and thumbnails already gate on the owning
 * tab's privacy flag; these tests pin the same gate for the storage-info
 * writes in [onTabUrlChange]/[updateStorageFootprint] and for [addDownload].
 */
@RunWith(RobolectricTestRunner::class)
class PrivatePersistenceLeakTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, WebDatabase::class.java)
        .allowMainThreadQueries().build()
    private val stores = TestStores(db)
    private val createdVms = mutableListOf<WebViewModel>()

    @AfterTest fun cleanup() {
        val m = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("onCleared")
        m.isAccessible = true
        createdVms.forEach { runCatching { m.invoke(it) } }
        createdVms.clear()
        context.getSharedPreferences("web_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db.close()
    }

    private fun vm(windowId: String, incognito: Boolean = false): WebViewModel {
        val v = WebViewModel(stores, context, windowId = windowId, incognito = incognito)
        createdVms += v
        shadowOf(Looper.getMainLooper()).idle()
        return v
    }

    private fun await(description: String, condition: () -> Boolean) {
        runBlocking {
            repeat(300) {
                shadowOf(Looper.getMainLooper()).idle()
                if (condition()) return@runBlocking
                delay(10)
            }
            assertTrue(condition(), "timed out: $description")
        }
    }

    /** Give every already-launched write a chance to land before asserting absence. */
    private fun settle() {
        runBlocking {
            repeat(50) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test fun privateTabUrlChangeDoesNotWriteStorageInfo() {
        val v = vm(windowId = "private-storage-url")
        await("initial tab") { v.tabs.isNotEmpty() }
        v.newTab(url = "https://public.example/", makeActive = true)
        v.newTab(url = "https://secret.example/", isPrivate = true, makeActive = false)
        val publicId = v.tabs.first { it.url == "https://public.example/" }.id
        val secretId = v.tabs.first { it.url == "https://secret.example/" }.id
        // The private tab is a background tab here: gating on the active
        // (normal) tab instead of the owning tab would still leak it.
        v.onTabUrlChange(secretId, "https://secret.example/page")
        v.onTabUrlChange(publicId, "https://public.example/page")
        await("public storage recorded") {
            v.storageInfos.value.any { it.origin == "https://public.example" }
        }
        settle()
        assertTrue(
            v.storageInfos.value.none { it.origin == "https://secret.example" },
            "private tab URL change leaked its origin into persisted storage info",
        )
    }

    @Test fun privateStorageFootprintAndDownloadAreNotPersisted() {
        val v = vm(windowId = "private-storage-download")
        await("initial tab") { v.tabs.isNotEmpty() }
        v.updateStorageFootprint(
            "https://secret.example", cookieCount = 3, hasLocalStorage = true,
            hasIndexedDb = true, hasServiceWorker = false, estBytes = 42, isPrivateTab = true,
        )
        v.addDownload("https://secret.example/file.zip", "file.zip", "application/zip", 42, isPrivateTab = true)
        v.updateStorageFootprint(
            "https://public.example", cookieCount = 1, hasLocalStorage = false,
            hasIndexedDb = false, hasServiceWorker = false, estBytes = 7, isPrivateTab = false,
        )
        v.addDownload("https://public.example/file.txt", "file.txt", "text/plain", 7, isPrivateTab = false)
        await("public storage recorded") {
            v.storageInfos.value.any { it.origin == "https://public.example" }
        }
        await("public download recorded") {
            v.downloads.value.any { it.url == "https://public.example/file.txt" }
        }
        settle()
        assertTrue(
            v.storageInfos.value.none { it.origin == "https://secret.example" },
            "private storage footprint leaked into persisted storage info",
        )
        assertTrue(
            v.downloads.value.none { it.url == "https://secret.example/file.zip" },
            "private download leaked into the persisted downloads list",
        )
    }

    @Test fun incognitoWindowWritesNoStorageInfoOrDownloads() {
        val v = vm(windowId = "private-incognito", incognito = true)
        await("initial tab") { v.tabs.isNotEmpty() }
        val tabId = v.activeTabId!!
        v.onTabUrlChange(tabId, "https://secret.example/page")
        v.updateStorageFootprint(
            "https://secret.example", cookieCount = 1, hasLocalStorage = true,
            hasIndexedDb = false, hasServiceWorker = false, estBytes = 1,
        )
        v.addDownload("https://secret.example/file.zip", "file.zip", "application/zip", 1)
        settle()
        assertTrue(v.storageInfos.value.none { it.origin == "https://secret.example" })
        assertTrue(v.downloads.value.none { it.url == "https://secret.example/file.zip" })
    }
}
