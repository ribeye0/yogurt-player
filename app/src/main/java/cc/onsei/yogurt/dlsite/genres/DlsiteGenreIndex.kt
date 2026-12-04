package cc.onsei.yogurt.dlsite.genres

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Public genre picker used by DLsite's advanced search. IDs are shared between storefronts. */
internal class DlsiteGenreIndex {
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()

    fun fetchLocale(locale: String): Map<Int, String> {
        val names = linkedMapOf<Int, String>()
        for (store in stores) {
            fetch(locale, store).forEach { (id, name) -> names.putIfAbsent(id, name) }
        }
        return names
    }

    private fun fetch(locale: String, store: String): Map<Int, String> {
        require(locale in localeKeys && store in stores)
        val request = Request.Builder().url("https://www.dlsite.com/$store/fsr/modal/lists?locale=$locale")
            .header("Accept", "application/json").header("X-Requested-With", "XMLHttpRequest").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Genre lookup failed (HTTP ${response.code})")
            val source = response.body?.source() ?: throw IOException("Missing genre response")
            if (source.request(1024L * 1024 + 1)) throw IOException("Genre response too large")
            parse(source.readUtf8())
        }
    }

    companion object {
        val localeKeys = mapOf("zh_TW" to "zhTw", "zh_CN" to "zhCn", "ja_JP" to "ja", "en_US" to "en")
        val stores = listOf("home", "maniax", "girls", "bl")

        fun parse(text: String): Map<Int, String> {
            val groups = JSONObject(text).get("genre_lists")
            // PHP encodes a sparse array as an object in some locales.
            val categories = when (groups) {
                is JSONArray -> (0 until groups.length()).map(groups::getJSONObject)
                is JSONObject -> groups.keys().asSequence().map(groups::getJSONObject).toList()
                else -> throw IOException("Invalid genre categories")
            }
            val names = mutableMapOf<Int, String>()
            for (category in categories) {
                val rows = category.getJSONArray("values")
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val id = row.get("value").toString().toIntOrNull()
                    val name = (row.get("name") as? String)?.trim()
                    if (id == null || id <= 0 || name.isNullOrEmpty()) throw IOException("Invalid genre entry")
                    val previous = names.put(id, name)
                    if (previous != null && previous != name) throw IOException("Conflicting names for genre $id")
                }
            }
            if (names.isEmpty()) throw IOException("Empty genre index")
            return names
        }
    }
}
