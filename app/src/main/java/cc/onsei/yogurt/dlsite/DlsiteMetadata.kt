package cc.onsei.yogurt.dlsite

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class ProductGenre(val name: String, val id: Int = 0, val labelLocale: String? = null)

internal data class ProductMetadata(
    val title: String,
    val circle: String?,
    val voices: List<String>?,
    val genres: List<ProductGenre>?,
    val translation: TranslationEdition? = null,
    val coverUrl: String? = null,
)

// A known translation can lack a usable reference to its original.
internal data class TranslationEdition(val originalId: String?, val translator: String? = null)

internal fun productLocale(locale: Locale): String = when (locale.language) {
    "ja" -> "ja_JP"
    "zh" -> when (locale.script) {
        "Hant" -> "zh_TW"
        "Hans" -> "zh_CN"
        else -> if (locale.country in setOf("TW", "HK", "MO")) "zh_TW" else "zh_CN"
    }
    else -> "en_US"
}

internal class ProductNotFound : IOException()

/** Public product information. This client has no WebView session or download credentials. */
internal class DlsiteMetadata {
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
    private val endpoint = "https://www.dlsite.com/home/api/=/product.json".toHttpUrl()

    suspend fun fetch(id: String, locale: String): ProductMetadata = withContext(Dispatchers.IO) {
        require(WorkIdParser.parse(id) == id && id.startsWith("RJ"))
        val url = endpoint.newBuilder().addQueryParameter("workno", id).addQueryParameter("locale", locale).build()
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) throw ProductNotFound()
            if (!response.isSuccessful) throw IOException("Product lookup failed")
            val source = response.body?.source() ?: throw IOException("Missing product response")
            if (source.request(2L * 1024 * 1024 + 1)) throw IOException("Product response is too large")
            parseProduct(id, source.readUtf8())
        }
    }
}

private fun JSONObject.nameField(key: String) = (opt(key) as? String)?.trim()?.takeIf(String::isNotEmpty)

private fun JSONArray.names(): List<String> = (0 until length()).map { index ->
    getJSONObject(index).nameField("name") ?: throw IOException("Missing metadata name")
}.distinct()

internal fun parseProduct(id: String, text: String): ProductMetadata {
    val products = JSONArray(text)
    val item = (0 until products.length()).mapNotNull(products::optJSONObject)
        .firstOrNull { it.nameField("workno") == id } ?: throw ProductNotFound()
    val creators = item.optJSONObject("creaters")
    val info = item.optJSONObject("translation_info")
    val original = info?.nameField("original_workno")
    val maker = item.nameField("maker_name")
    val translation = if (info != null && (info.optBoolean("is_child") || info.optBoolean("is_parent") ||
            info.optBoolean("is_translation_bonus_child") || (original != null && !original.equals(id, true)))) {
        // Only an individual translated edition credits its translator as the maker.
        TranslationEdition(
            originalId = original?.let(WorkIdParser::parse)?.takeIf { it != id && it.startsWith("RJ") },
            translator = maker.takeIf { !info.optBoolean("is_parent") &&
                (info.optBoolean("is_child") || info.optBoolean("is_translation_bonus_child")) },
        )
    } else null
    return ProductMetadata(
        title = item.nameField("work_name") ?: throw IOException("Missing product title"),
        circle = maker,
        voices = creators?.let { it.optJSONArray("voice_by")?.names() ?: emptyList() },
        genres = item.optJSONArray("genres")?.let { rows ->
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val translated = row.nameField("name")
                val name = translated ?: row.nameField("name_base") ?: throw IOException("Missing genre name")
                val genreId = row.opt("id")?.toString()?.toIntOrNull()?.takeIf { it > 0 } ?: 0
                ProductGenre(name, genreId, labelLocale = if (translated == null) "ja_JP" else null)
            }.distinct()
        },
        translation = translation,
        coverUrl = item.optJSONObject("image_main")?.nameField("url")?.let { raw ->
            (if (raw.startsWith("//")) "https:$raw" else raw).toHttpUrlOrNull()
                ?.takeIf { it.isHttps && it.host in setOf("img.dlsite.jp", "img.dlsite.com") &&
                    it.port == 443 && it.username.isEmpty() && it.password.isEmpty() }?.toString()
        },
    )
}
