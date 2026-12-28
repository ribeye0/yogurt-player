package cc.onsei.yogurt.download

import java.io.File
import java.util.zip.ZipException

internal const val MAX_VOLUMES = 64
internal fun invalidVolumes(): Nothing = throw TransferFailure(DownloadIssue.Split)

internal data class VolumeSelection(val stem: String, val order: List<Int>)

private val numbered = Regex("""(.+)\.part([0-9]+)\.(exe|rar)""", RegexOption.IGNORE_CASE)
private val legacy = Regex("""(.+)\.(exe|rar|r[0-9]{2})""", RegexOption.IGNORE_CASE)

/** A selection represents exactly one work. Never use a document name as a staging path. */
internal fun orderVolumes(names: List<String>): VolumeSelection {
    if (names.size !in 1..MAX_VOLUMES) invalidVolumes()
    for (name in names) {
        if (name.isBlank() || name.startsWith('.') || name.any { it == '/' || it == '\\' || it.isISOControl() })
            throw TransferFailure(DownloadIssue.Archive)
    }
    if (names.size == 1) {
        val name = names.single()
        if (numbered.matches(name) || name.substringAfterLast('.').matches(Regex("(?i)r[0-9]{2}"))) invalidVolumes()
        val stem = name.substringBeforeLast('.')
        if (name.substringAfterLast('.', "").lowercase() !in setOf("zip", "exe", "rar") || stem.isBlank())
            throw TransferFailure(DownloadIssue.Archive)
        return VolumeSelection(stem, listOf(0))
    }
    val modern = names.any { numbered.matches(it) }
    val parts = names.map { name ->
        val match = (if (modern) numbered else legacy).matchEntire(name) ?: invalidVolumes()
        val suffix = match.groupValues[2].lowercase()
        val index = when {
            modern -> suffix.toIntOrNull() ?: invalidVolumes()
            suffix == "exe" || suffix == "rar" -> 1
            else -> suffix.drop(1).toInt() + 2
        }
        if (index != 1 && name.endsWith(".exe", true)) invalidVolumes()
        match.groupValues[1] to index
    }
    val order = names.indices.sortedBy { parts[it].second }
    val stem = parts[order.first()].first
    order.forEachIndexed { i, index ->
        if (!parts[index].first.equals(stem, true) || parts[index].second != i + 1) invalidVolumes()
    }
    return VolumeSelection(stem, order)
}

/** A single archive remains a file. A split archive is an atomically published numbered directory. */
internal fun File.archiveParts(): List<File> {
    if (!isDirectory) return listOf(this)
    val files = listFiles()?.filter { it.name.toIntOrNull() != null } ?: throw ZipException("Unreadable archive")
    if (files.size !in 2..MAX_VOLUMES) invalidVolumes()
    return (1..files.size).map { resolve(it.toString()).takeIf(File::isFile) ?: invalidVolumes() }
}
