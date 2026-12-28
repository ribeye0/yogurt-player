package cc.onsei.yogurt.dlsite

import cc.onsei.yogurt.download.MAX_VOLUMES
import cc.onsei.yogurt.download.invalidVolumes
import okhttp3.HttpUrl
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class SplitPage(val url: HttpUrl) : IOException("Volume list")

/** Accept only the store's numbered download routes for the requested work.
 * Never persist URLs, cookies, or response bodies in download metadata. */
internal fun splitLinks(page: HttpUrl, html: String, workId: String): List<HttpUrl> {
    val links = sortedMapOf<Int, HttpUrl>()
    for (match in Regex("""["']([^"'<>\s]{1,2048})["']""").findAll(html)) {
        val value = match.groupValues[1].replace("&amp;", "&")
        if (!value.contains("/number/")) continue
        val url = page.resolve(value) ?: continue
        if (url.host != "www.dlsite.com" || !url.isHttps || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty()) continue
        val path = url.pathSegments
        if (path.take(3) != listOf("home", "download", "=")) continue
        if (path.count { it == "number" } != 1 || path.count { it == "product_id" } != 1) continue
        val id = path.getOrNull(path.indexOf("product_id") + 1)?.removeSuffix(".html")
        if (!workId.equals(id, true)) continue
        val n = path.getOrNull(path.indexOf("number") + 1)?.removeSuffix(".html")?.toIntOrNull() ?: invalidVolumes()
        if (n !in 1..MAX_VOLUMES) invalidVolumes()
        val previous = links.put(n, url)
        if (previous != null && previous != url) invalidVolumes()
    }
    if (links.size < 2 || links.lastKey() != links.size) invalidVolumes()
    return links.values.toList()
}

internal data class RemoteVolume(val url: HttpUrl, val size: Long, val validator: String?)

internal fun List<RemoteVolume>.totalSize(): Long = fold(0L) { sum, part ->
    if (part.size <= 0 || part.size > Long.MAX_VALUE - sum) invalidVolumes()
    sum + part.size
}

internal data class DownloadedBytes(val size: Long, val total: Long)

internal fun downloadProgress(file: File): DownloadedBytes? {
    if (!file.isDirectory) return ArchivePartial.read(file)?.let { DownloadedBytes(it.size, it.total) }
    val sizes = file.resolve("sizes")
    if (sizes.length() !in 1..4096) return null
    return try {
        val lengths = sizes.readLines().map { it.toLongOrNull()?.takeIf { n -> n > 0 } ?: return null }
        if (lengths.size !in 2..MAX_VOLUMES) return null
        var size = 0L
        for ((i, length) in lengths.withIndex()) {
            if (file.resolve("${i + 1}").length() == length) size += length
            else {
                size += ArchivePartial.read(file.resolve("${i + 1}.partial"))?.size ?: 0
                break
            }
        }
        DownloadedBytes(size, lengths.sum()).takeIf { size > 0 }
    } catch (_: IOException) { null }
}

/** Each completed part is renamed atomically. In-flight parts keep their own Range validator. */
internal suspend fun downloadVolumes(
    directory: File, volumes: List<RemoteVolume>, progress: (Long, Long) -> Unit,
    fetch: suspend (HttpUrl, File, (Long, Long) -> Unit) -> Unit,
) {
    val total = volumes.totalSize()
    val sizes = directory.resolve("sizes")
    val manifest = volumes.joinToString("\n") { it.size.toString() }
    if (directory.exists() && (sizes.length() !in 1..4096 || sizes.readText() != manifest)) {
        if (!directory.deleteRecursively()) throw IOException("Cannot reset transfer")
    }
    if (!directory.exists()) {
        if (!directory.mkdir()) throw IOException("Cannot create volume directory")
        sizes.writeText(manifest)
    }
    var base = 0L
    for ((index, part) in volumes.withIndex()) {
        val file = directory.resolve("${index + 1}")
        val temp = directory.resolve("${index + 1}.partial")
        val meta = ArchivePartial.metadata(temp)
        val unchanged = part.validator == null ||
            (meta.length() in 1..1024 && meta.readText() == "${part.size}\n${part.validator}")
        if (!file.isFile || file.length() != part.size || !unchanged) {
            Files.deleteIfExists(file.toPath())
            fetch(part.url, temp) { count, _ -> progress(base + count, total) }
            if (temp.length() != part.size) invalidVolumes()
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        base += part.size
        progress(base, total)
    }
}
