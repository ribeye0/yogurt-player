package cc.onsei.yogurt.data.repository

import android.util.Base64
import androidx.room.withTransaction
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal enum class SkipReason { NOT_FOUND, AMBIGUOUS, INSUFFICIENT_ID }
internal data class SkippedFavorite(val title: String, val product: String?, val reason: SkipReason)
internal data class FavoriteRestoreResult(val matched: Int, val skipped: List<SkippedFavorite>)

internal class FavoriteBackup(private val db: YogurtDatabase) {
    private val favorites = db.favoriteDao()

    // Identical to v1 library backups. Local IDs can change when another phone indexes the files.
    private suspend fun signature(work: Work): String? {
        val paths = db.trackDao().scanRecords(work.id).filter { it.available }.mapNotNull {
            if (it.scanPath?.contains('#') == true || it.fileUri.startsWith("file:")) it.relativeAudioPath(work.localPath) else null
        }.toSortedSet()
        if (paths.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        for (path in paths) {
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        return Base64.encodeToString(digest.digest(), Base64.NO_WRAP)
    }

    suspend fun export(output: OutputStream) {
        val document = db.withTransaction {
            val groups = favorites.backupGroups()
            val members = groups.flatMap { it.workIds }.toSet()
            val works = JSONArray()
            for (work in db.workDao().getAllWorks().first()) {
                if (work.id !in members) continue
                works.put(JSONObject().put("id", work.id).put("title", work.title).put("product", work.dlsiteWorkId)
                    .put("signature", if (work.dlsiteWorkId == null) signature(work) else null))
            }
            val collections = JSONArray()
            for ((collection, ids) in groups) collections.put(JSONObject().put("name", collection.name)
                .put("default", collection.isDefault).put("members", JSONArray(ids.sorted())))
            JSONObject().put("format", "yogurt-favorites").put("version", 1)
                .put("works", works).put("collections", collections)
        }
        val bytes = document.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES)
        output.write(bytes)
    }

    suspend fun restore(input: InputStream): FavoriteRestoreResult {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= MAX_BYTES)
            bytes.write(buffer, 0, count)
        }
        val document = JSONObject(bytes.toString("UTF-8"))
        require(document.getString("format") in setOf("yogurt-favorites", "yogurt-library") && document.getInt("version") == 1)
        val groups = document.getJSONArray("collections").objects()
        require(groups.count { it.getBoolean("default") } == 1)
        val members = groups.flatMap { group ->
            val array = group.getJSONArray("members")
            List(array.length()) { array.getString(it) }
        }.toSet()
        val works = document.getJSONArray("works").objects()
        val saved = works.associateBy { it.getString("id") }
        require(saved.size == works.size && saved.keys.containsAll(members))

        return db.withTransaction {
            val library = db.workDao().getAllWorks().first()
            val byId = library.associateBy { it.id }
            val products = library.groupBy { it.dlsiteWorkId }
            val localTitles = products[null].orEmpty().groupBy { it.title }
            val signatures = mutableMapOf<String, String?>()
            val candidates = members.associateWith { id ->
                val item = saved.getValue(id)
                val product = item.optString("product").takeUnless { item.isNull("product") }
                val sameId = byId[id]?.takeIf { it.dlsiteWorkId == null }
                when {
                    product != null -> products[product].orEmpty()
                    sameId != null -> listOf(sameId)
                    else -> localTitles[item.getString("title")].orEmpty().filter { work ->
                        val fingerprint = item.optString("signature")
                        fingerprint.isNotEmpty() && signatures.getOrPut(work.id) { signature(work) } == fingerprint
                    }
                }
            }
            val counts = candidates.values.mapNotNull { it.singleOrNull()?.id }.groupingBy { it }.eachCount()
            val unique = mutableMapOf<String, String>()
            val skipped = mutableListOf<SkippedFavorite>()
            for ((id, options) in candidates) {
                val target = options.singleOrNull()
                if (target != null && counts[target.id] == 1) {
                    unique[id] = target.id
                    continue
                }
                val item = saved.getValue(id)
                val product = if (item.isNull("product")) null else item.getString("product")
                val reason = when {
                    options.isNotEmpty() -> SkipReason.AMBIGUOUS
                    product == null && item.optString("signature").isEmpty() -> SkipReason.INSUFFICIENT_ID
                    else -> SkipReason.NOT_FOUND
                }
                skipped += SkippedFavorite(item.getString("title"), product, reason)
            }
            for (group in groups) {
                val name = if (group.isNull("name")) null else group.getString("name").also { require(it.isNotBlank()) }
                val collection = favorites.findOrCreate(name)
                val array = group.getJSONArray("members")
                favorites.setMembership(collection, (0 until array.length()).mapNotNull { unique[array.getString(it)] }, true)
                if (group.getBoolean("default")) favorites.setDefault(collection)
            }
            FavoriteRestoreResult(unique.size, skipped.sortedBy { it.title })
        }
    }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    private companion object { const val MAX_BYTES = 32 * 1024 * 1024 }
}
