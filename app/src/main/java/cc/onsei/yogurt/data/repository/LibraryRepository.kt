package cc.onsei.yogurt.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.room.withTransaction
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

data class RescanResult(val scanned: Int, val failed: Int, val skippedSources: Int = 0)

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

    fun getAllWorks(): Flow<List<Work>> = workDao.getAllWorks()

    fun trackCounts() = trackDao.countsByWork()

    fun getAllTracks(): Flow<List<Track>> = trackDao.getAllTracks()

    fun searchWorks(query: String): Flow<List<Work>> = workDao.searchWorks(query)

    suspend fun getWorkById(id: String): Work? = workDao.getWorkById(id)

    internal suspend fun findByProduct(id: String) = workDao.findByProduct(id)

    fun getTracksForWork(workId: String): Flow<List<Track>> = trackDao.getTracksForWork(workId)

    suspend fun toggleFavorite(workId: String, isFavorite: Boolean) {
        workDao.updateFavorite(workId, isFavorite)
    }

    suspend fun updateTrackPosition(trackId: Long, positionMs: Long) {
        trackDao.updatePlaybackPosition(trackId, positionMs)
    }

    suspend fun savePlaybackProgress(trackId: Long, position: Long) = database.withTransaction {
        trackDao.updatePlaybackPosition(trackId, position)
        workDao.touchTrackWork(trackId, System.currentTimeMillis())
    }

    suspend fun updateWorkLastPlayed(workId: String) {
        workDao.updateLastPlayed(workId, System.currentTimeMillis())
    }

    suspend fun deleteWork(work: Work) {
        workDao.deleteWork(work)
    }

    /** Include SAF selections as well as downloaded works discovered in app storage. */
    suspend fun rescan(context: Context): RescanResult = withContext(Dispatchers.IO) {
        val sources = getAllWorks().first().mapNotNull { it.localPath }.toMutableSet()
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

    /** Older imports stored only one file from a WAV/MP3 pair. Upgrade each source on first open. */
    internal suspend fun ensureAllAudioIndexed(context: Context, workId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            importLock.withLock {
                val work = workDao.getWorkById(workId) ?: return@withLock
                val path = work.localPath ?: return@withLock
                if (work.allAudioFilesIndexed) return@withLock
                val source = if (path.startsWith("content://")) readTree(context.contentResolver, Uri.parse(path))
                    else readDirectory(File(path))
                indexSource(context, source, null)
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
        return database.withTransaction { applyScan(source, scan, title, replaceSource) }
    }

    private suspend fun applyScan(source: LibrarySource, scan: LibraryScan, title: String?, replaceSource: String?): Work {
        val dlsiteId = WorkIdParser.parse(source.name) ?: workFolderId.find(source.name)?.value?.uppercase()
        val previous = workDao.findBySource(source.location) ?: dlsiteId?.let { workDao.findByProduct(it) }
        val previousRoot = previous?.localPath
        if (previousRoot != null && previousRoot != source.location && previousRoot != replaceSource) {
            throw LibrarySourceConflict(dlsiteId ?: previous.id, previousRoot, source.location)
        }
        if (previous?.localPath != source.location && scan.tracks.isEmpty()) throw NoSupportedAudio()
        val work = previous ?: Work(id = dlsiteId ?: "local_${UUID.randomUUID()}", title = title ?: source.name,
            dlsiteWorkId = dlsiteId, workType = "SOU")
        val scannedWork = work.copy(title = if (work.dlsiteTitle == null) title ?: work.title else work.title,
            dlsiteWorkId = work.dlsiteWorkId ?: dlsiteId, localPath = source.location, coverUri = scan.cover?.uri,
            allAudioFilesIndexed = true, folderKey = source.folder.key, folderName = source.folder.name)
        if (previous == null) workDao.insertWork(scannedWork)

        val records = trackDao.scanRecords(work.id)
        val byUri = records.associateBy { it.fileUri }
        val byPath = records.filter { it.scanPath != null }.groupBy { it.scanPath }
        fun scanPath(file: LibraryFile) = source.location + "#" + Uri.encode(file.path)
        fun recordFor(file: LibraryFile) = byUri[file.uri] ?: byPath[scanPath(file)]?.singleOrNull()
            ?: previousRoot?.takeIf { it == replaceSource }?.let { byPath[it + "#" + Uri.encode(file.path)]?.singleOrNull() }
        val seen = mutableSetOf<Long>()
        var changed = scannedWork != previous
        for ((index, item) in scan.tracks.withIndex()) {
            val audio = item.audio
            val existing = recordFor(audio)
            val track = (existing ?: Track(workId = work.id, title = audio.stem, fileUri = audio.uri)).copy(
                title = audio.stem, fileUri = audio.uri, trackNumber = index + 1,
                subtitleUri = item.subtitle?.uri, scanPath = scanPath(audio), available = true,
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

    private companion object {
        val workFolderId = Regex("""(?:RJ|BJ|VJ)\d{6,8}""", RegexOption.IGNORE_CASE)
    }
}
