package cc.onsei.yogurt.translation

import java.io.IOException

internal enum class SavedSubtitleProgress { NONE, PARTIAL, COMPLETE }

enum class SubtitleStorageIssue { FOLDER, CONFLICT }

private val Checkpoint.hasProgress get() = complete || windows.isNotEmpty() || plan != null

/** JSON is committed first. An unavailable folder must not discard an inference result. */
internal class GeneratedSubtitleStore(
    private val cache: TranslationCache,
    private val task: SubtitleTask,
    private val directory: SubtitleDirectory?,
    private val legacyDirectory: SubtitleDirectory? = null,
) {
    var issue: SubtitleStorageIssue? = null
        private set

    private fun synchronize(action: (SubtitleDirectory) -> Unit) {
        issue = try {
            action(directory ?: throw IOException("No writable sibling folder"))
            null
        } catch (_: SubtitleFileConflict) {
            SubtitleStorageIssue.CONFLICT
        } catch (_: IOException) {
            SubtitleStorageIssue.FOLDER
        } catch (_: RuntimeException) {
            // A DocumentsProvider can reject a supported operation or disappear.
            SubtitleStorageIssue.FOLDER
        }
    }

    fun isComplete() = inspectProgress() == SavedSubtitleProgress.COMPLETE

    /** Checking a row in the picker must not export, migrate or delete the user's files. */
    fun inspectProgress(): SavedSubtitleProgress {
        var saved = try {
            cache.read()
        } catch (_: IOException) {
            Checkpoint()
        }
        if (saved.complete) return SavedSubtitleProgress.COMPLETE
        for (file in listOfNotNull(directory, legacyDirectory)) {
            val portable = try {
                file.inspect()?.let { GeneratedVtt.decode(task, it) }
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            } ?: continue
            saved = reconcile(saved, portable)
            if (saved.complete) return SavedSubtitleProgress.COMPLETE
        }
        return if (saved.hasProgress) SavedSubtitleProgress.PARTIAL else SavedSubtitleProgress.NONE
    }

    fun restore(): Checkpoint {
        var saved = cache.read()
        fun merge(text: String): Checkpoint {
            val portable = GeneratedVtt.decode(task, text)
            val merged = reconcile(saved, portable)
            if (merged != saved) {
                saved = merged
                cache.save(merged)
            }
            return portable
        }
        synchronize { dir ->
            // Restore the legacy copy first, even if a third-party file blocks the new name.
            val legacy = try {
                legacyDirectory?.read()?.also { merge(it) }
            } catch (_: SubtitleFileConflict) {
                null
            }
            val text = dir.read()
            val portable = text?.let(::merge)
            if (saved != portable && (saved.hasProgress || legacy != null)) {
                dir.write(GeneratedVtt.encode(task, saved))
            }
            if (legacy != null && legacyDirectory?.read() == legacy) legacyDirectory.delete()
        }
        return saved
    }

    // Two copies may each have translated a different part of the track near its playhead.
    private fun reconcile(local: Checkpoint, portable: Checkpoint): Checkpoint {
        if (!local.hasProgress) return portable
        // An older VTT may still be present after a failed SAF write. Preserve the
        // more recent wording for common windows, including an explicit restore.
        if (portable.complete) {
            if (local.revision <= portable.revision) return portable
            return portable.copy(windows = portable.windows.mapValuesTo(mutableMapOf()) { (window, lines) ->
                local.windows[window] ?: lines
            }, revision = local.revision)
        }
        if (local == portable || (local.complete && local.revision >= portable.revision)) return local
        val windows = local.windows.toMutableMap()
        val existing = local.windows.keys.sortedBy { it.start }
        var index = 0
        for ((w, cues) in portable.windows.entries.sortedBy { it.key.start }) {
            while (index < existing.size && existing[index].end <= w.start) index++
            if (index == existing.size || existing[index].start >= w.end ||
                (w in windows && portable.revision > local.revision)) windows[w] = cues
        }
        val plan = (local.plan ?: portable.plan)?.let { includeCompleted(it, windows.keys) }
        val duration = if (local.plan != null) local.durationMs else portable.durationMs
        return Checkpoint(windows, local.complete || (plan != null && windows.keys.containsAll(plan)), plan, duration,
            maxOf(local.revision, portable.revision))
    }

    private var pendingExports = 0
    private var lastExport: Long? = null

    /** Commit every result privately; publish the first, every eighth, and the final window. */
    fun saveProgress(saved: Checkpoint) {
        cache.save(saved)
        pendingExports++
        val last = lastExport
        if (last == null || saved.complete || pendingExports >= 8 ||
            android.os.SystemClock.elapsedRealtime() - last >= 60_000) export(saved)
    }

    fun flush() {
        if (pendingExports > 0 || (lastExport != null && issue != null)) export(cache.read())
    }

    fun save(saved: Checkpoint) {
        cache.save(saved)
        export(saved)
    }

    private fun export(saved: Checkpoint) {
        lastExport = android.os.SystemClock.elapsedRealtime()
        pendingExports = 0
        synchronize { dir ->
            dir.write(GeneratedVtt.encode(task, saved))
        }
    }

    fun delete() {
        for (file in listOfNotNull(directory, legacyDirectory)) {
            try {
                file.read()?.let {
                    GeneratedVtt.verifiedBody(task, it)
                    file.delete()
                }
            } catch (_: SubtitleFileConflict) {
                // The file belongs to the user. Only remove our private snapshot.
            }
        }
        cache.delete()
    }
}
