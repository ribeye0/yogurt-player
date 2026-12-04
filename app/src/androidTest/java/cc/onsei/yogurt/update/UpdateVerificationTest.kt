package cc.onsei.yogurt.update

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class UpdateVerificationTest {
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
