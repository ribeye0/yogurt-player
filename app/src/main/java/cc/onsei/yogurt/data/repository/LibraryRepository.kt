package cc.onsei.yogurt.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.room.withTransaction
import cc.onsei.yogurt.data.db.ExcludedFolder
import cc.onsei.yogurt.data.db.DocumentWork
import cc.onsei.yogurt.data.db.WorkAttachment
import cc.onsei.yogurt.data.db.voiceRoles
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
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

data class RescanResult(
    val scanned: Int,
    val failed: Int,
    val skippedSources: Int = 0,
    val removed: Int = 0,
    val pendingWrites: Boolean = false,
    val unreadableRoots: List<String> = emptyList(),
)

private const val DISCOVERY_FOLLOW_UP_MS = 24 * 60 * 60 * 1000L
internal const val AUDIO_WRITE_QUIET_MS = 3_000L

internal data class ScanReviewItem(val id: String, val title: String, val source: String)
internal data class ScanCleanup(val removed: Int = 0, val review: List<ScanReviewItem> = emptyList())
internal data class ScanProgress(val rootName: String, val rootIndex: Int, val rootCount: Int,
    val completed: Int = 0, val total: Int = 0, val workName: String? = null)

/**
 * Repository managing voice works and audio tracks in the local library.
 */
class LibraryRepository(
    private val database: YogurtDatabase,
    private val readAudioDuration: (Context, Uri) -> Long? = ::audioDurationMs,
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

    internal suspend fun refreshDurationLimit(context: Context, seconds: Int) = withContext(Dispatchers.IO) {
        importLock.withLock {
            if (seconds > 0) {
                while (true) {
                    val batch = trackDao.unmeasuredTracks()
                    if (batch.isEmpty()) break
                    val measured = batch.associate { it.id to readAudioDuration(context, Uri.parse(it.fileUri)) }
                    database.withTransaction { measured.forEach { (id, duration) -> trackDao.saveDuration(id, duration) } }
                }
            }
            trackDao.applyDurationLimit(seconds * 1000L)
        }
    }

    internal suspend fun unavailableTracks(ids: List<Long>): Set<Long> =
        ids.toSet() - ids.chunked(800).flatMap { trackDao.availableIds(it) }.toSet()

    fun trackCounts() = trackDao.countsByWork()

    fun getAllTracks(): Flow<List<Track>> = trackDao.getAllTracks()

    fun searchWorks(query: String): Flow<List<Work>> = workDao.searchWorks(query)

    suspend fun getWorkById(id: String): Work? = workDao.getWorkById(id)

    internal suspend fun findByProduct(id: String) = workDao.findByProduct(id)?.takeUnless { trackDao.allMissing(it.id) }

    internal fun getAttachments(workId: String) = database.attachmentDao().observe(workId)

    suspend fun availableTrack(id: Long): Track? = trackDao.getTrackById(id)?.takeIf { it.available }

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

    internal val deletionJournal get() = database.workDeletionDao()

    internal suspend fun downloadIdForDeletion(expected: Work): String {
        val current = workDao.getWorkById(expected.id)
        val product = current?.dlsiteWorkId ?: return expected.id
        return if (current.publishedImport && workDao.findByProduct(product)?.id == expected.id) product else expected.id
    }

    internal suspend fun deleteLocalWork(context: Context, expected: Work, protected: Collection<String>,
        downloadId: String = expected.id, beforeRemoval: suspend () -> Unit = {}, cleanSubtitles: suspend (List<Track>) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            importLock.withLock {
                val work = workDao.getWorkById(expected.id)
                    ?: throw WorkDeletionIssue(cc.onsei.yogurt.R.string.delete_local_changed)
                if (work.localPath != expected.localPath || work.createdAt != expected.createdAt || downloadIdForDeletion(work) != downloadId)
                    throw WorkDeletionIssue(cc.onsei.yogurt.R.string.delete_local_changed)
                val others = workDao.otherWorkLocations(work.id)
                val location = work.localPath ?: throw WorkDeletionIssue(cc.onsei.yogurt.R.string.delete_local_unsafe)
                val saved = deletionJournal.savedPath(work.id)
                val path = deletionPath(context, location)
                if (saved != null && path != null && saved != path)
                    throw WorkDeletionIssue(cc.onsei.yogurt.R.string.delete_local_changed)
                val deleteFiles = prepareFolderDeletion(context, work, protected + others, path, saved)
                if (saved == null && path != null) deletionJournal.rememberPath(work.id, path)
                beforeRemoval()
                deleteFiles()
                cleanSubtitles(trackDao.scanRecords(work.id))
                database.withTransaction {
                    workDao.deleteWork(work)
                    deletionJournal.finish(work.id)
                    if (database.downloadDao().get(downloadId)?.phase == "Completed") database.downloadDao().remove(downloadId)
                }
            }
        }

    suspend fun deleteWork(work: Work) {
        workDao.deleteWork(work)
    }

    internal suspend fun removeWorksUnderRoot(context: Context, root: Uri, remaining: List<Uri>) = withContext(Dispatchers.IO) {
        importLock.withLock {
            val removed = workDao.getAllWorks().first().filter { work ->
                !work.publishedImport && work.isUnderRoot(context, root) && remaining.none { work.isUnderRoot(context, it, keepIfUnknown = true) }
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
                if (work.publishedImport) continue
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
                // Older entries have no provenance. A child URI can also belong to a ZIP import.
                if (item in approved) removed += work else review += item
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

    /** Find numbered works beneath grouping folders; keep unnumbered audio under its original work. */
    internal suspend fun scanRoots(context: Context, roots: Set<String>, directories: WorkDirectories,
        onlyNewWorks: Boolean = false, pullToRefresh: Boolean = false, onProgress: (ScanProgress) -> Unit = {}): RescanResult = withContext(Dispatchers.IO) {
        val since = if (pullToRefresh) 0L else System.currentTimeMillis() - DISCOVERY_FOLLOW_UP_MS
        val known = mutableMapOf<Pair<String?, String>, KnownFolder>()
        val absent = mutableListOf<String>()
        val restoredImports = mutableListOf<DocumentWork>()
        val selected = roots.intersect(directories.roots.first())
        // Reconcile before discovery so a moved RJ can reclaim its old identity in this pass.
        importLock.withLock {
            val presence = SourcePresence(context.contentResolver)
            for (row in workDao.documentSources()) {
                if (!row.available && !row.publishedImport) continue
                val present = presence.present(row, selected)
                when {
                    !row.available -> if (present == true) restoredImports.add(row)
                    present == false -> absent.add(row.id)
                    else -> {
                        val uri = Uri.parse(row.path)
                        if (Docs.isTreeUri(uri)) known[uri.authority to documentId(uri)] = KnownFolder(
                            uri, row.id, onlyNewWorks && row.discoveryChangedAt != null && row.discoveryChangedAt >= since
                        )
                    }
                }
            }
            if (absent.isNotEmpty()) database.withTransaction {
                absent.chunked(800).forEach { trackDao.markWorksMissing(it) }
            }
        }
        val scan = FolderScan(context, known, onlyNewWorks)
        val unreadable = mutableListOf<String>()
        rootLoop@ for ((rootIndex, root) in roots.sorted().withIndex()) {
            try {
                if (root !in directories.roots.first()) continue
                val uri = Uri.parse(root)
                val progress = ScanProgress(folderLabel(context, uri), rootIndex + 1, roots.size)
                onProgress(progress)
                val name = documentName(context.contentResolver, treeDocument(uri)) ?: throw java.io.IOException()
                val branches = if (folderProductId(name) != null) listOf(FolderChild(uri, name, true)) else
                    folderChildren(context.contentResolver, uri).filter { it.directory && !it.name.startsWith(".yogurt-") }
                var total = branches.size
                var completed = 0
                for (branch in branches) {
                    var branchSize = 1
                    directories.whileSelected(root) {
                        scan.branch(branch) { index, size, work ->
                            branchSize = size
                            onProgress(progress.copy(completed = completed + index, total = total + size - 1, workName = work))
                        }
                    } ?: continue@rootLoop
                    completed += branchSize
                    total += branchSize - 1
                }
                onProgress(progress.copy(completed = completed, total = total))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                scan.failed++
                if (onlyNewWorks) unreadable.add(folderLabel(context, Uri.parse(root)))
            }
        }
        // ZIP and DLsite imports may live outside all configured scan roots.
        for (row in restoredImports) scan.restoreImport(row)
        RescanResult(scan.scanned, scan.failed, scan.skipped, absent.size + scan.removed, scan.pendingWrites, unreadable)
    }

    private data class KnownFolder(val uri: Uri, val workId: String, val followUp: Boolean)
    private data class SplitParent(val workId: String, val trackIds: Map<String, Long>)

    private inner class FolderScan(private val context: Context, private val known: Map<Pair<String?, String>, KnownFolder>,
        private val onlyNewWorks: Boolean) {
        private fun skipKnown(key: Pair<String?, String>) = onlyNewWorks && known[key]?.followUp == false
        private val visited = mutableSetOf<Pair<String?, String>>()
        var pendingWrites = false
        var scanned = 0
        var failed = 0
        var skipped = 0
        var removed = 0

        // Keep file and subtitle URIs stable if an overlapping root already granted access.
        private fun sourceUri(entry: FolderChild): Uri =
            known[entry.uri.authority to documentId(entry.uri)]?.uri?.takeIf {
                it == entry.uri || context.checkUriPermission(treeDocument(it), android.os.Process.myPid(), android.os.Process.myUid(),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
            } ?: entry.uri

        suspend fun restoreImport(row: DocumentWork) {
            val saved = mutableListOf<Work>()
            importLock.withLock {
                val work = workDao.getWorkById(row.id) ?: return
                if (work.localPath != row.path || !trackDao.allMissing(work.id)) return
                save(FolderChild(Uri.parse(row.path), work.title, true), saved)
            }
            saved.forEach(requestMetadata)
        }

        suspend fun branch(entry: FolderChild, progress: (Int, Int, String) -> Unit) {
            val saved = mutableListOf<Work>()
            try {
                importLock.withLock {
                    progress(0, 1, entry.name)
                    if (folderProductId(entry.name) != null) {
                        save(entry, saved)
                        return@withLock
                    }
                    val oldFolder = known[entry.uri.authority to documentId(entry.uri)]
                    val parent = oldFolder?.let { workDao.getWorkById(it.workId) }
                    if (parent?.dlsiteWorkId != null || parent?.publishedImport == true) {
                        save(entry, saved)
                        return@withLock
                    }
                    val children = mutableListOf<FolderChild>()
                    // A local album can also be a grouping folder. Look for new numbered
                    // children there without rebuilding the album's track list.
                    val remainder = readTree(context.contentResolver, sourceUri(entry), children::add,
                        includeFiles = !skipKnown(entry.uri.authority to documentId(entry.uri)), checkAudioWrites = onlyNewWorks)
                    if (onlyNewWorks) {
                        children.removeAll { skipKnown(it.uri.authority to documentId(it.uri)) }
                        if (children.isEmpty() && remainder.files.none { it.extension in audioExtensions }) {
                            return@withLock
                        }
                    }
                    if (children.isEmpty()) {
                        save(entry, saved, remainder)
                        return@withLock
                    }
                    val split = parent?.let { work ->
                        val tracks = trackDao.scanRecords(work.id).filter { it.available }.mapNotNull { track ->
                            val file = Uri.parse(track.fileUri)
                            if (file.authority == entry.uri.authority && Docs.isTreeUri(file)) documentId(file) to track.id else null
                        }.toMap()
                        SplitParent(work.id, tracks)
                    }
                    var complete = true
                    val hasLooseAudio = remainder.files.any { it.extension in audioExtensions }
                    val size = children.size + if (hasLooseAudio) 1 else 0
                    for ((index, child) in children.withIndex()) {
                        progress(index, size, child.name)
                        if (!save(child, saved, split = split)) complete = false
                    }
                    // A failed or conflicting child can still depend on the old aggregate.
                    if (complete || parent == null) {
                        if (hasLooseAudio) {
                            progress(children.size, size, entry.name)
                            save(entry, saved, remainder)
                        } else if (!onlyNewWorks && parent != null && children.any { (it.uri.authority to documentId(it.uri)) in visited }) {
                            workDao.deleteWork(parent)
                            removed++
                        } else if (!onlyNewWorks && parent != null) {
                            save(entry, saved, remainder)
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed++ }
            finally { saved.forEach(requestMetadata) }
        }

        private suspend fun save(entry: FolderChild, saved: MutableList<Work>, source: LibrarySource? = null,
            split: SplitParent? = null): Boolean {
            val key = entry.uri.authority to documentId(entry.uri)
            if (skipKnown(key)) return true
            if (key in visited && (onlyNewWorks || split == null)) return true
            return try {
                val observed = known[key]?.takeIf { it.followUp }
                if (onlyNewWorks && observed == null) {
                    // A duplicate RJ at another location may have been intentionally kept out.
                    // Avoid opening its audio files again on every foreground visit.
                    val existing = folderProductId(entry.name)?.let { findByProduct(it) }
                    if (existing?.localPath != null) {
                        if (!sameFolderDocument(existing.localPath, entry.uri.toString())) skipped++
                        return false
                    }
                }
                val incoming = source ?: readTree(context.contentResolver, sourceUri(entry),
                    checkAudioWrites = onlyNewWorks, listedName = entry.name.takeIf { observed != null })
                val empty = incoming.files.none { it.extension in audioExtensions }
                if (empty && (onlyNewWorks || key !in known)) return true
                val cached = if (observed != null) {
                    val tracks = trackDao.scanRecords(observed.workId).filter { it.available }.associateBy { it.fileUri }
                    val audio = incoming.files.filter { it.extension in audioExtensions }
                    // Discovery only extends an existing work. A partial provider listing
                    // must never mark old tracks missing or discard their playback state.
                    if (!audio.mapTo(HashSet()) { it.uri }.containsAll(tracks.keys)) return false
                    if (audio.all { it.uri in tracks && tracks[it.uri]?.discoverySize == it.size }) return true
                    tracks
                } else emptyMap()
                if (onlyNewWorks && System.currentTimeMillis() - incoming.newestAudioWriteMs in 0..AUDIO_WRITE_QUIET_MS) {
                    pendingWrites = true
                    return false
                }
                val work = indexSource(context, incoming, null, known[key]?.uri?.toString(), split, discovery = onlyNewWorks, cached = cached)
                if (visited.add(key)) {
                    if (empty) removed++ else {
                        if (observed == null) saved.add(work)
                        scanned++
                    }
                }
                true
            } catch (e: CancellationException) { throw e }
            catch (_: NoSupportedAudio) { true }
            catch (_: LibrarySourceConflict) { skipped++; false }
            catch (_: Exception) { failed++; false }
        }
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
        import(context, title, replaceSource, published = true) { readTree(context.contentResolver, publish()) }

    private suspend fun import(context: Context, title: String?, replaceSource: String?, published: Boolean = false, readSource: suspend () -> LibrarySource): Result<Work> =
        withContext(Dispatchers.IO) {
            try {
                val work = importLock.withLock {
                    indexSource(context, readSource(), title, replaceSource, published = published)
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

    private suspend fun indexSource(context: Context, source: LibrarySource, title: String?, replaceSource: String? = null, split: SplitParent? = null, published: Boolean = false,
        discovery: Boolean = false, cached: Map<String, Track> = emptyMap()): Work {
        val scan = scanLibrary(source.files) { file ->
            GeneratedVtt.isExport(file.name) { context.contentResolver.openInputStream(Uri.parse(file.uri)) }
        }
        val roots = excludedFolders.first().map(Uri::parse)
        val excludedUris = if (roots.isEmpty()) emptySet() else scan.tracks.mapNotNullTo(HashSet()) { track ->
            track.audio.uri.takeIf { location -> roots.any { locationUnderRoot(context, it, location) } }
        }
        val minimumMs = UserPreferencesRepository(context).filterShortAudioSeconds.first() * 1000L
        val durations = if (minimumMs <= 0) emptyMap() else scan.tracks.associate { track ->
            val audio = track.audio
            val old = cached[audio.uri]
            audio.uri to if (old != null && old.durationChecked && old.discoverySize == audio.size)
                old.durationMs else readAudioDuration(context, Uri.parse(audio.uri))
        }
        return database.withTransaction { applyScan(source, scan, title, replaceSource, excludedUris, split, published, durations, minimumMs, discovery) }
    }

    private suspend fun applyScan(source: LibrarySource, scan: LibraryScan, title: String?, replaceSource: String?, excludedUris: Set<String>, split: SplitParent?, published: Boolean,
        durations: Map<String, Long?>, minimumMs: Long, discovery: Boolean): Work {
        val dlsiteId = folderProductId(source.name)
        val previous = workDao.findBySource(source.location) ?: dlsiteId?.let { workDao.findByProduct(it) }
            ?: replaceSource?.takeIf { sameFolderDocument(it, source.location) }?.let { workDao.findBySource(it) }
        val previousRoot = previous?.localPath
        val restoring = previous != null && previousRoot != source.location && trackDao.allMissing(previous.id)
        if (previousRoot != null && previousRoot != source.location && previousRoot != replaceSource && !restoring) {
            throw LibrarySourceConflict(dlsiteId ?: previous.id, previousRoot, source.location)
        }
        if (previous?.localPath != source.location && scan.tracks.isEmpty()) throw NoSupportedAudio()
        val work = previous ?: Work(id = dlsiteId ?: "local_${UUID.randomUUID()}", title = title ?: source.name,
            dlsiteWorkId = dlsiteId, workType = "SOU")
        var scannedWork = work.copy(title = if (work.dlsiteTitle == null) title ?: work.title else work.title,
            dlsiteWorkId = work.dlsiteWorkId ?: dlsiteId, localPath = source.location, localCoverUri = scan.cover?.uri,
            discoveryChangedAt = if (discovery) System.currentTimeMillis() else null,
            publishedImport = published || (work.publishedImport && (previousRoot == source.location || sameFolderDocument(previousRoot.orEmpty(), source.location))),
            allAudioFilesIndexed = true, attachmentsIndexed = true, folderKey = source.folder.key, folderName = source.folder.name)
        if (previous == null) workDao.insertWork(scannedWork)

        val attachmentsChanged = replaceAttachments(work.id, source.files)

        val records = trackDao.scanRecords(work.id)
        val byUri = records.associateBy { it.fileUri }
        val byPath = records.filter { it.scanPath != null }.groupBy { it.scanPath }
        fun scanPath(file: LibraryFile) = source.location + "#" + Uri.encode(file.path)
        fun recordFor(file: LibraryFile) = byUri[file.uri] ?: byPath[scanPath(file)]?.singleOrNull()
            ?: previousRoot?.takeIf { it == replaceSource || restoring }?.let { byPath[it + "#" + Uri.encode(file.path)]?.singleOrNull() }
        val parent = split?.let { workDao.getWorkById(it.workId) }
        val seen = mutableSetOf<Long>()
        var changed = scannedWork != previous || attachmentsChanged
        var inheritedMembership = false
        for ((index, item) in scan.tracks.withIndex()) {
            val audio = item.audio
            val inherited = split?.trackIds?.get(documentId(Uri.parse(audio.uri)))?.let {
                trackDao.trackInWork(split.workId, it)
            }
            val existing = recordFor(audio) ?: inherited
            val resume = inherited?.takeIf { it.id == parent?.lastTrackId &&
                (work.lastTrackId == null || (parent.lastPlayedAt ?: 0) >= (work.lastPlayedAt ?: 0)) }
            if (inherited != null) inheritedMembership = true
            val track = (existing ?: Track(workId = work.id, title = audio.stem, fileUri = audio.uri)).copy(
                workId = work.id, title = audio.stem, fileUri = audio.uri, trackNumber = index + 1,
                lastPositionMs = resume?.lastPositionMs ?: existing?.lastPositionMs ?: 0L,
                discoverySize = if (discovery) audio.size else null,
                durationMs = durations[audio.uri], durationChecked = audio.uri in durations,
                belowDurationLimit = durations[audio.uri]?.let { it < minimumMs } == true,
                subtitleUri = item.subtitle?.uri, scanPath = scanPath(audio), available = true, excluded = audio.uri in excludedUris,
                subtitleIdentityUri = existing?.subtitleIdentityUri ?: existing?.fileUri?.takeIf { it != audio.uri },
            )
            if (existing != null) {
                check(seen.add(existing.id)) { "Ambiguous track identity" }
                if (track != existing) trackDao.updateTrack(track)
                if (inherited != null && inherited.id == parent?.lastTrackId) {
                    if (resume != null) {
                        scannedWork = scannedWork.copy(lastTrackId = track.id, lastPlayedAt = parent.lastPlayedAt)
                        changed = true
                    }
                    workDao.clearMovedResumeTrack(parent.id, inherited.id)
                }
                // This file may already have been imported through a separately selected root.
                if (inherited != null && inherited.id != track.id) trackDao.markMissing(inherited.id)
            } else {
                trackDao.insertTrack(track)
            }
            if (track != existing) changed = true
        }
        for (missing in records.filter { it.available && it.id !in seen }) {
            trackDao.markMissing(missing.id)
            changed = true
        }
        if (parent != null && inheritedMembership) favorites.copyMemberships(parent.id, work.id)
        if (changed && (previous != null || scannedWork.lastTrackId != null)) {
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

}

internal fun audioDurationMs(context: Context, uri: Uri): Long? = try {
    val metadata = android.media.MediaMetadataRetriever()
    try {
        metadata.setDataSource(context, uri)
        metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
    } finally {
        metadata.release()
    }
} catch (_: Exception) {
    // Some supported files and document providers cannot report duration.
    null
}
