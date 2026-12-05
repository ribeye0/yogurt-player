package cc.onsei.yogurt.update

import android.app.DownloadManager
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class UpdateVerificationTest {
    @Test fun queuedDownloadCanBeTrackedImmediatelyAndAfterReopening() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int) = target.getSharedPreferences("test_$name", mode)
            override fun getCacheDir(): File = target.cacheDir.resolve("update-tracking-test")
            override fun getExternalFilesDir(type: String?): File? = target.getExternalFilesDir("update-tracking-test")
        }
        val release = UpdateRelease("1.2.3", 1L, "ab".repeat(32))
        val url = "https://127.0.0.1:1/update-tracking-test.apk"
        val store = UpdateDownload(context) { url }
        try {
            store.enqueue(release, wifiOnly = true)
            val id = requireNotNull(store.transfer(release)).id
            val restored = UpdateDownload(context) { url }
            assertEquals(release, restored.pending())
            assertEquals(id, restored.transfer(release)?.id)
            val manager = target.getSystemService(DownloadManager::class.java)
            manager.query(DownloadManager.Query().setFilterById(id)).use {
                assertTrue(it.moveToFirst())
                assertEquals(url, it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)))
            }
        } finally {
            store.clear(release)
        }
        assertNull(store.pending())
        assertNull(store.transfer(release))
    }

    @Test fun damagedAndInvalidDownloadsNeverBecomeInstallable() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(target.cacheDir.toPath(), "update-verification").toFile()
        val context = object : ContextWrapper(target) {
            override fun getExternalFilesDir(type: String?): File = root.resolve("external").apply { mkdirs() }
            override fun getCacheDir(): File = root.resolve("cache")
        }
        try {
            val store = UpdateDownload(context)
            val data = "incomplete APK".toByteArray()
            val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            val release = UpdateRelease("1.2.3", data.size.toLong(), hash)
            val source = context.getExternalFilesDir("updates").resolve(release.filename)
            source.writeBytes(data)
            for (invalid in listOf(release.copy(size = data.size + 1L), release.copy(sha256 = "00".repeat(32)), release)) {
                assertThrows(IllegalArgumentException::class.java) { store.installIntent(invalid) }
                assertTrue(context.cacheDir.walk().none { it.isFile })
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
