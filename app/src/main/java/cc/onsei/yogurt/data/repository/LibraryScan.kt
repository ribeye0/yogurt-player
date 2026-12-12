package cc.onsei.yogurt.data.repository

import cc.onsei.yogurt.subtitle.subtitleExtensions
import cc.onsei.yogurt.subtitle.matchingSidecar
import cc.onsei.yogurt.dlsite.WorkIdParser

private val embeddedProductId = Regex("""(?:RJ|BJ|VJ)\d{6,8}(?!\d)""", RegexOption.IGNORE_CASE)

internal fun folderProductId(name: String): String? =
    WorkIdParser.parse(name) ?: embeddedProductId.find(name)?.value?.uppercase()

internal data class LibraryFile(val path: String, val uri: String, val size: Long? = null) {
    val name = path.substringAfterLast('/')
    val directory = path.substringBeforeLast('/', "")
    val extension = name.substringAfterLast('.', "").lowercase()
    val stem = name.substringBeforeLast('.')
}

internal data class ScannedTrack(val audio: LibraryFile, val subtitle: LibraryFile?)

internal data class LibraryScan(val cover: LibraryFile?, val tracks: List<ScannedTrack>)

internal val audioExtensions = setOf("mp3", "wav", "flac", "m4a", "aac", "ogg", "opus")
private val imageTypes = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp")
private val videoTypes = mapOf("mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska",
    "webm" to "video/webm", "mov" to "video/quicktime", "avi" to "video/x-msvideo", "wmv" to "video/x-ms-wmv",
    "mpg" to "video/mpeg", "mpeg" to "video/mpeg", "3gp" to "video/3gpp")
internal fun attachmentMime(extension: String): String? = imageTypes[extension] ?: videoTypes[extension]
private val coverNames = listOf("cover", "title", "folder", "main", "thumb")
private val coverWord = Regex("(?<![a-z])(?:cover|title|folder|main|thumb)(?![a-z])", RegexOption.IGNORE_CASE)

/** Separate the two halves of a path such as Disc1/wav/bonus to pair it with Disc1/mp3/bonus. */
private data class AudioGroup(val parent: String, val insideFormat: String?, val stem: String, val format: String?)

private fun LibraryFile.group(): AudioGroup {
    if (extension != "mp3" && extension != "wav") return AudioGroup(directory, null, stem, extension)
    val parts = directory.split('/')
    val formatIndex = parts.indexOfLast { it.equals(extension, ignoreCase = true) }
    if (formatIndex < 0) return AudioGroup(directory, null, stem, null)
    return AudioGroup(parts.take(formatIndex).joinToString("/"), parts.drop(formatIndex + 1).joinToString("/"), stem, null)
}

internal fun scanLibrary(files: List<LibraryFile>, isGenerated: (LibraryFile) -> Boolean): LibraryScan {
    val sorted = files.sortedBy { it.path }
    val audioGroups = sorted.filter { it.extension in audioExtensions }.groupBy { it.group() }
    val groups = audioGroups.entries.sortedWith(compareBy({ it.key.parent }, { it.key.insideFormat }, { it.key.stem }))
        .flatMap { (_, versions) ->
            // Ambiguous same-format copies are distinct tracks.
            if (versions.distinctBy { it.extension }.size < versions.size) versions.map { listOf(it) }
            else listOf(versions.sortedByDescending { it.extension == "mp3" })
        }
    val stemCounts = groups.groupingBy { it.first().stem.lowercase() }.eachCount()
    val subtitles = sorted.filter {
        it.extension in subtitleExtensions &&
            !(it.directory.substringAfterLast('/') == "sub" && isGenerated(it))
    }
    val byDirectory = subtitles.groupBy { it.directory }
    val tracks = groups.flatMap { versions ->
        val matches = versions.associateWith { audio ->
            val sub = if (audio.directory.isEmpty()) "sub" else "${audio.directory}/sub"
            val nearby = byDirectory[audio.directory].orEmpty() + byDirectory[sub].orEmpty()
            matchingSidecar(audio.name, nearby) { it.name }
        }.toMutableMap()
        if (matches.values.all { it == null } && stemCounts[versions.first().stem.lowercase()] == 1) {
            for (audio in versions) matches[audio] = matchingSidecar(audio.name, subtitles) { it.name }
        }
        val sharedSubtitle = matches.values.firstOrNull { it != null }
        versions.map { ScannedTrack(it, matches[it] ?: sharedSubtitle) }
    }.sortedBy { it.audio.path }
    val images = sorted.filter { it.extension in imageTypes }
    val cover = images.minWithOrNull(compareBy<LibraryFile>(
        { file -> when {
            file.stem.lowercase() in coverNames -> 0
            coverWord.containsMatchIn(file.stem) -> 1
            else -> 2
        } },
        { file -> file.path.count { it == '/' } },
        { file -> coverNames.indexOf(file.stem.lowercase()).let { if (it < 0) coverNames.size else it } },
        { it.path },
    ))
    return LibraryScan(cover, tracks)
}
