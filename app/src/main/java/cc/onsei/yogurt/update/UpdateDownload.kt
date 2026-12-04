package cc.onsei.yogurt.update

import android.app.DownloadManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import cc.onsei.yogurt.R
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal class UpdateFileProvider : FileProvider()

internal class IncompatibleSignature : IOException()

internal data class Transfer(val id: Long, val status: Int, val bytes: Long)

internal class UpdateDownload(
    private val context: Context,
    private val downloadUrl: (UpdateRelease) -> String = UpdateRelease::url,
) {
    private val manager = context.getSystemService(DownloadManager::class.java)
    private val prefs = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)
    private val verified get() = File(context.cacheDir, "app-update/ready/update.apk")
    private val stagingFile get() = File(context.cacheDir, "app-update/verifying.apk")
    private fun destination(release: UpdateRelease) =
        File(context.getExternalFilesDir("updates") ?: throw IOException("Storage unavailable"), release.filename)

    fun pending(): UpdateRelease? = prefs.getString("release", null)?.let(UpdateRelease::decode)

    fun enqueue(release: UpdateRelease, wifiOnly: Boolean) {
        val request = DownloadManager.Request(Uri.parse(downloadUrl(release)))
            .setDestinationUri(Uri.fromFile(destination(release)))
            .setTitle(context.getString(R.string.update_download_version, release.version))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        if (wifiOnly) request.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
        // Persist the destination before enqueue. It also identifies the system job after process death.
        check(prefs.edit().putString("release", release.encode()).commit())
        manager.enqueue(request)
    }

    fun transfer(release: UpdateRelease): Transfer? {
        val target = Uri.fromFile(destination(release)).toString()
        manager.query(DownloadManager.Query()).use { rows ->
            while (rows.moveToNext()) {
                if (rows.getString(rows.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)) == target) {
                    fun number(column: String) = rows.getLong(rows.getColumnIndexOrThrow(column))
                    return Transfer(number(DownloadManager.COLUMN_ID), number(DownloadManager.COLUMN_STATUS).toInt(),
                        number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                }
            }
        }
        return null
    }

    fun clear(release: UpdateRelease) {
        transfer(release)?.let { manager.remove(it.id) }
        destination(release).delete()
        verified.delete()
        stagingFile.delete()
        check(prefs.edit().remove("release").commit())
    }

    fun verify(release: UpdateRelease) {
        val apk = verified
        val staging = stagingFile
        apk.parentFile?.mkdirs()
        try {
            val source = destination(release)
            require(source.length() == release.size)
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                java.security.DigestInputStream(input, digest).use { hashed ->
                    staging.outputStream().use { output -> require(hashed.copyTo(output) == release.size) }
                }
            }
            val expected = release.sha256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            require(MessageDigest.isEqual(digest.digest(), expected))
            val pm = context.packageManager
            val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val candidate = requireNotNull(pm.getPackageArchiveInfo(staging.path, PackageManager.GET_SIGNING_CERTIFICATES))
            require(candidate.packageName == installed.packageName && candidate.versionName == release.version &&
                candidate.longVersionCode > installed.longVersionCode)
            val currentKeys = requireNotNull(installed.signingInfo).apkContentsSigners.toSet()
            val newSigning = requireNotNull(candidate.signingInfo)
            val compatible = currentKeys.isNotEmpty() && (currentKeys == newSigning.apkContentsSigners.toSet() ||
                (!newSigning.hasMultipleSigners() && currentKeys.size == 1 &&
                    currentKeys.single() in newSigning.signingCertificateHistory))
            if (!compatible) throw IncompatibleSignature()
            if (!staging.renameTo(apk)) throw IOException("Cannot store verified update")
        } finally {
            staging.delete()
        }
    }

    fun installIntent(release: UpdateRelease): Intent {
        if (!verified.isFile || verified.length() != release.size) verify(release)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", verified)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").apply {
            clipData = ClipData.newRawUri("APK", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
