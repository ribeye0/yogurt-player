package cc.onsei.yogurt.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.room.withTransaction
import cc.onsei.yogurt.data.db.ExcludedFolder
import cc.onsei.yogurt.data.db.WorkAttachment
import cc.onsei.yogurt.data.db.voiceRoles
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.dlsite.WorkIdParser
import cc.onsei.yogurt.translation.GeneratedVtt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

internal class NoSupportedAudio : IllegalArgumentException("No supported audio files found in folder")

class LibrarySourceConflict(val workId: String, val existing: String, val incoming: String) : Exception()

data class RescanResult(val scanned: Int, val failed: Int, val skippedSources: Int = 0, val removed: Int = 0)

internal data class ScanReviewItem(val id: String, val title: String, val source: String)
internal data class ScanCleanup(val removed: Int = 0, val review: List<ScanReviewItem> = emptyList())
internal data class ScanProgress(val rootName: String, val rootIndex: Int, val rootCount: Int,
    val completed: Int = 0, val total: Int = 0, val workName: String? = null)

/**
 * Repository managing voice works and audio tracks in the local library.
 */
class LibraryRepository(
    private val database: YogurtDatabase,
    internal val requestMetadata: (Work) -> Unit = {},
) {
    internal fun observeDetails(id: String) = database.workMetadataDao().observe(id)
    internal fun observeCardNames() = database.workMetadataDao().observeCardNames(voiceRoles)

    private val workDao = database.workDao()
    private val trackDao = database.trackDao()

    internal suspend fun backfillSourceFolders(context: Context) = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        for (work in workDao.sourcesWithoutFolder()) {
            val location = work.localPath ?: continue
            val uri = Uri.parse(location)
            val folder = try {
                val root = if (uri.pathSegments.getOrNull(2) == "document") uri else
                    Docs.buildDocumentUriUsingTree(uri, Docs.getTreeDocumentId(uri))
                val name = documentName(resolver, root) ?: continue
                sourceFolder(location, name, resolver)
            } catch (_: Exception) { continue }
            workDao.saveSourceFolder(work.id, location, folder.key, folder.name)
        }
    }

    fun getAllWorks(): Flow<List<Work>> = workDao.visibleWorks()

    private val exclusions = database.exclusionDao()
    internal val excludedFolders = exclusions.folders()

    internal suspend fun setFolderExcluded(context: Context, folder: Uri, exclude: Boolean): Set<Long> = withContext(Dispatchers.IO) {
        importLock.withLock {
            val current = excludedFolders.first()
            val updated = if (exclude) current.toSet() + folder.toString() else current.toSet() - folder.toString()
            if (current.toSet() == updated) return@withLock emptySet()
            val roots = updated.map(Uri::parse)
            val changes = exclusions.audio().filter { track ->
                roots.any { locationUnderRoot(context, it, track.fileUri) } != track.excluded
            }
            database.withTransaction {
                if (exclude) exclusions.add(ExcludedFolder(folder.toString())) else exclusions.remove(folder.toString())
                changes.groupBy { !it.excluded }.forEach { (hidden, rows) ->
                    rows.chunked(800).forEach { batch -> exclusions.setExcluded(batch.map { it.id }, hidden) }
                }
            }
            changes.filterNot { it.excluded }.mapTo(HashSet()) { it.id }
        }
    }

    fun trackCounts() = trackDao.countsByWork()

    fun getAllTracks(): Flow<List<Track>> = trackDao.getAllTracks()

    fun searchWorks(query: String): Flow<List<Work>> = workDao.searchWorks(query)

    suspend fun getWorkById(id: String): Work? = workDao.getWorkById(id)

    internal suspend fun findByProduct(id: String) = workDao.findByProduct(id)

    internal fun getAttachments(workId: String) = database.attachmentDao().observe(workId)

    fun getTracksForWork(workId: String): Flow<List<Track>> = trackDao.getTracksForWork(workId)

    internal val favorites = database.favoriteDao()

    suspend fun updateTrackPosition(trackId: Long, positionMs: Long) {
        trackDao.updatePlaybackPosition(trackId, positionMs)
    }

    suspend fun savePlaybackProgress(trackId: Long, position: Long) = database.withTransaction {
        trackDao.updatePlaybackPosition(trackId, position)
        workDao.rememberTrack(trackId)
    }

    internal fun recentlyPlayed() = workDao.getRecentlyPlayed()

    internal suspend fun recordPlayedTrack(trackId: Long, time: Long) = workDao.recordPlayedTrack(trackId, time)

    suspend fun deleteWork(work: Work) {
        workDao.deleteWork(work)
    }

    internal suspend fun removeWorksUnderRoot(context: Context, root: Uri, remaining: List<Uri>) = withContext(Dispatchers.IO) {
        importLock.withLock {
            val removed = workDao.getAllWorks().first().filter { work ->
                work.isUnderRoot(context, root) && remaining.none { work.isUnderRoot(context, it, keepIfUnknown = true) }
            }
            workDao.deleteWorks(removed)
        }
    }

    internal suspend fun reconcileScanSources(context: Context, selected: List<Uri>, retired: List<Uri>,
        downloadFolder: Uri, approved: Set<ScanReviewItem>): ScanCleanup = withContext(Dispatchers.IO) {
        importLock.withLock {
            val downloads = database.downloadDao().all().associateBy { it.workId }
            val removed = mutableListOf<Work>()
            val review = mutableListOf<ScanReviewItem>()
            for (work in workDao.getAllWorks().first()) {
                val location = work.localPath ?: continue
                if (selected.any { work.isUnderRoot(context, it, keepIfUnknown = true) }) continue
                if (retired.any { work.isUnderRoot(context, it) }) {
                    removed += work
                    continue
                }
                val source = Uri.parse(location)
                if (source.scheme != "content" || !Docs.isTreeUri(source)) continue
                val destination = downloads[work.dlsiteWorkId ?: work.id]?.destination?.let(Uri::parse)
                if (work.isUnderRoot(context, downloadFolder) || work.isUnderRoot(context, defaultDownloadTree) ||
                    (destination != null && work.isUnderRoot(context, destination))) continue
                val item = ScanReviewItem(work.id, work.title, location)
                // A non-product child under a parent grant could only have come from the multi-work scanner.
                val scannedChild = work.id.startsWith("local_") && work.dlsiteWorkId == null &&
                    documentId(source) != Docs.getTreeDocumentId(source)
                if (scannedChild || item in approved) removed += work else review += item
            }
            workDao.deleteWorks(removed)
            ScanCleanup(removed.size, review.sortedBy { it.title })
        }
    }

    /** Include SAF selections as well as downloaded works discovered in app storage. */
    suspend fun rescan(context: Context): RescanResult = withContext(Dispatchers.IO) {
        val sources = workDao.getAllWorks().first().mapNotNull { it.localPath }.toMutableSet()
        val library = context.getExternalFilesDir(null)?.resolve("library")
        var failures = 0
        if (library != null && library.isDirectory) {
            val directories = library.listFiles()
            if (directories == null) failures++
            else directories.filter { it.isDirectory }.forEach { sources.add(it.absolutePath) }
        }
        var skippedSources = 0
        var successes = 0
        for (source in sources) {
            val result = if (source.startsWith("content://")) importFromFolder(context, Uri.parse(source))
                else importFromDirectory(context, File(source))
            when {
                result.isSuccess -> successes++
                result.exceptionOrNull() is LibrarySourceConflict -> skippedSources++
                else -> failures++
            }
        }
        RescanResult(successes, failures, skippedSources)
    }

    /** Each immediate child is one work. A selected RJ folder is itself a work. */
    internal suspend fun scanRoots(context: Context, roots: Set<String>, directories: WorkDirectories,
        onProgress: (ScanProgress) -> Unit = {}): RescanResult = withContext(Dispatchers.IO) {
        val known = workDao.getAllWorks().first().mapNotNull { it.localPath }.filter { it.startsWith("content://") }
            .map(Uri::parse).filter(Docs::isTreeUri).associateBy { it.authority to documentId(it) }
        val visited = mutableSetOf<Pair<String?, String>>()
        var scanned = 0
        var failed = 0
        var skipped = 0
        rootLoop@ for ((rootIndex, root) in roots.sorted().withIndex()) {
            try {
                if (root !in directories.roots.first()) continue
                val uri = Uri.parse(root)
                val rootProgress = ScanProgress(folderLabel(context, uri), rootIndex + 1, roots.size)
                onProgress(rootProgress)
                val name = documentName(context.contentResolver, treeDocument(uri)) ?: throw java.io.IOException()
                val works = if (workFolderId.containsMatchIn(name)) listOf(FolderChild(uri, name, true)) else
                    folderChildren(context.contentResolver, uri).filter { it.directory && !it.name.startsWith(".yogurt-") }
                for ((index, entry) in works.withIndex()) {
                    onProgress(rootProgress.copy(completed = index, total = works.size, workName = entry.name))
                    val child = entry.uri
                    val key = child.authority to documentId(child)
                    if (!visited.add(key)) continue
                    val existing = known[key]
                    // Prefer an existing usable grant to keep playback and sidecar URIs stable.
                    val source = existing?.takeIf {
                        context.checkUriPermission(treeDocument(it), android.os.Process.myPid(), android.os.Process.myUid(),
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    } ?: child
                    val result = directories.whileSelected(root) {
                        importFromFolder(context, source, replaceSource = existing?.toString())
                    } ?: continue@rootLoop
                    when (result.exceptionOrNull()) {
                        null -> scanned++
                        is NoSupportedAudio -> Unit
                        is LibrarySourceConflict -> skipped++
                        else -> failed++
                    }
                }
                onProgress(rootProgress.copy(completed = works.size, total = works.size))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed++ }
        }
        RescanResult(scanned, failed, skipped)
    }

    private val importLock = Mutex()

    suspend fun importFromFolder(context: Context, treeUri: Uri, replaceSource: String? = null): Result<Work> =
        import(context, null, replaceSource) { readTree(context.contentResolver, treeUri) }

    suspend fun importFromDirectory(context: Context, directory: File, defaultTitle: String? = null, replaceSource: String? = null): Result<Work> =
        import(context, defaultTitle, replaceSource) { readDirectory(directory) }

    /** Keep publication and import under the same lock used by manual imports and rescans. */
    internal suspend fun publishAndImport(context: Context, directory: File, title: String?, replaceSource: String? = null, publish: suspend () -> Unit) =
        import(context, title, replaceSource) {
            publish()
            readDirectory(directory)
        }

    internal suspend fun publishTreeAndImport(context: Context, title: String?, replaceSource: String?, publish: suspend () -> Uri) =
        import(context, title, replaceSource) { readTree(context.contentResolver, publish()) }

    private suspend fun import(context: Context, title: String?, replaceSource: String?, readSource: suspend () -> LibrarySource): Result<Work> =
        withContext(Dispatchers.IO) {
            try {
                val work = importLock.withLock {
                    indexSource(context, readSource(), title, replaceSource)
                }
                requestMetadata(work)
                Result.success(work)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /** Populate missing file indexes on first open, sharing the import and rescan lock. */
    internal suspend fun ensureAllAudioIndexed(context: Context, workId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            importLock.withLock {
                val work = workDao.getWorkById(workId) ?: return@withLock
                val path = work.localPath ?: return@withLock
                if (work.allAudioFilesIndexed && work.attachmentsIndexed) return@withLock
                val source = if (path.startsWith("content://")) readTree(context.contentResolver, Uri.parse(path))
                    else readDirectory(File(path))
                if (work.allAudioFilesIndexed) {
                    database.withTransaction {
                        if (workDao.getWorkById(workId)?.localPath == path) {
                            replaceAttachments(workId, source.files)
                            workDao.markAttachmentsIndexed(workId)
                        }
                    }
                } else indexSource(context, source, null)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun indexSource(context: Context, source: LibrarySource, title: String?, replaceSource: String? = null): Work {
        val scan = scanLibrary(source.files) { file ->
            GeneratedVtt.isExport(file.name) { context.contentResolver.openInputStream(Uri.parse(file.uri)) }
        }
        val roots = excludedFolders.first().map(Uri::parse)
        val excludedUris = if (roots.isEmpty()) emptySet() else scan.tracks.mapNotNullTo(HashSet()) { track ->
            track.audio.uri.takeIf { location -> roots.any { locationUnderRoot(context, it, location) } }
        }
        return database.withTransaction { applyScan(source, scan, title, replaceSource, excludedUris) }
    }

    private suspend fun applyScan(source: LibrarySource, scan: LibraryScan, title: String?, replaceSource: String?, excludedUris: Set<String>): Work {
        val dlsiteId = WorkIdParser.parse(source.name) ?: workFolderId.find(source.name)?.value?.uppercase()
        val previous = workDao.findBySource(source.location) ?: dlsiteId?.let { workDao.findByProduct(it) }
            ?: replaceSource?.takeIf { sameFolderDocument(it, source.location) }?.let { workDao.findBySource(it) }
        val previousRoot = previous?.localPath
        if (previousRoot != null && previousRoot != source.location && previousRoot != replaceSource) {
            throw LibrarySourceConflict(dlsiteId ?: previous.id, previousRoot, source.location)
        }
        if (previous?.localPath != source.location && scan.tracks.isEmpty()) throw NoSupportedAudio()
        val work = previous ?: Work(id = dlsiteId ?: "local_${UUID.randomUUID()}", title = title ?: source.name,
            dlsiteWorkId = dlsiteId, workType = "SOU")
        val scannedWork = work.copy(title = if (work.dlsiteTitle == null) title ?: work.title else work.title,
            dlsiteWorkId = work.dlsiteWorkId ?: dlsiteId, localPath = source.location, localCoverUri = scan.cover?.uri,
            allAudioFilesIndexed = true, attachmentsIndexed = true, folderKey = source.folder.key, folderName = source.folder.name)
        if (previous == null) workDao.insertWork(scannedWork)

        val attachmentsChanged = replaceAttachments(work.id, source.files)

        val records = trackDao.scanRecords(work.id)
        val byUri = records.associateBy { it.fileUri }
        val byPath = records.filter { it.scanPath != null }.groupBy { it.scanPath }
        fun scanPath(file: LibraryFile) = source.location + "#" + Uri.encode(file.path)
        fun recordFor(file: LibraryFile) = byUri[file.uri] ?: byPath[scanPath(file)]?.singleOrNull()
            ?: previousRoot?.takeIf { it == replaceSource }?.let { byPath[it + "#" + Uri.encode(file.path)]?.singleOrNull() }
        val seen = mutableSetOf<Long>()
        var changed = scannedWork != previous || attachmentsChanged
        for ((index, item) in scan.tracks.withIndex()) {
            val audio = item.audio
            val existing = recordFor(audio)
            val track = (existing ?: Track(workId = work.id, title = audio.stem, fileUri = audio.uri)).copy(
                title = audio.stem, fileUri = audio.uri, trackNumber = index + 1,
                subtitleUri = item.subtitle?.uri, scanPath = scanPath(audio), available = true, excluded = audio.uri in excludedUris,
                subtitleIdentityUri = existing?.subtitleIdentityUri ?: existing?.fileUri?.takeIf { it != audio.uri },
            )
            if (existing != null) {
                check(seen.add(existing.id)) { "Ambiguous track identity" }
                if (track != existing) trackDao.updateTrack(track)
            } else {
                trackDao.insertTrack(track)
            }
            if (track != existing) changed = true
        }
        for (missing in records.filter { it.available && it.id !in seen }) {
            trackDao.markMissing(missing.id)
            changed = true
        }
        if (previous != null && changed) {
            val updated = scannedWork.copy(updatedAt = System.currentTimeMillis())
            workDao.updateWork(updated)
            return updated
        }
        return scannedWork
    }

    private suspend fun replaceAttachments(workId: String, files: List<LibraryFile>): Boolean {
        val dao = database.attachmentDao()
        val remaining = dao.indexed(workId).associateByTo(HashMap()) { it.path }
        val added = mutableListOf<WorkAttachment>()
        val updated = mutableListOf<WorkAttachment>()
        for (file in files) {
            val mime = attachmentMime(file.extension) ?: continue
            val prior = remaining.remove(file.path)
            if (prior == null) added.add(WorkAttachment(workId, file.path, file.uri, mime))
            else if (prior.uri != file.uri || prior.mime != mime) updated.add(prior.copy(uri = file.uri, mime = mime))
        }
        if (remaining.isEmpty() && added.isEmpty() && updated.isEmpty()) return false
        remaining.keys.chunked(500).forEach { dao.remove(workId, it) }
        if (added.isNotEmpty()) dao.insert(added)
        if (updated.isNotEmpty()) dao.update(updated)
        return true
    }

    private companion object {
        val workFolderId = Regex("""(?:RJ|BJ|VJ)\d{6,8}""", RegexOption.IGNORE_CASE)
    }
}
