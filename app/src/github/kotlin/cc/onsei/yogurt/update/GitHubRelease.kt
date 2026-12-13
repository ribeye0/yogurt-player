package cc.onsei.yogurt.update

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private val stableVersion = Regex("""(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,2})""")

internal fun versionRank(version: String): Int {
    val parts = requireNotNull(stableVersion.matchEntire(version)).groupValues
    return parts[1].toInt() * 1_000_000 + parts[2].toInt() * 1_000 + parts[3].toInt()
}

// v0.1.0 and v0.1.1 also use this asset name to find direct upgrades.
private fun apkFilename(version: String) = "Yogurt-v$version.apk"

internal data class UpdateRelease(val version: String, val size: Long, val sha256: String, val notes: String = "") {
    init {
        versionRank(version)
        require(size > 0 && sha256.matches(Regex("[0-9a-f]{64}")))
    }
    val filename get() = apkFilename(version)
    val url get() = "https://github.com/ribeye0/yogurt-player/releases/download/v$version/$filename"

    fun encode(): String = JSONObject().put("version", version).put("size", size).put("sha256", sha256)
        .put("notes", notes).toString()

    companion object {
        fun decode(json: String): UpdateRelease = JSONObject(json).run {
            UpdateRelease(getString("version"), getLong("size"), getString("sha256"), optString("notes"))
        }
    }
}

internal class GitHubRelease {
    private val client by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }

    fun newerThan(installed: String): UpdateRelease? {
        val request = Request.Builder().url("https://api.github.com/repos/ribeye0/yogurt-player/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        client.newCall(request).execute().use {
            if (it.code == 404) return null
            if (!it.isSuccessful) throw IOException("Release lookup failed (${it.code})")
            return parse(JSONObject(requireNotNull(it.body).string()), installed)
        }
    }

    companion object {
        fun parse(json: JSONObject, installed: String): UpdateRelease? {
            if (json.getBoolean("draft") || json.getBoolean("prerelease")) return null
            val tag = json.getString("tag_name")
            require(tag.startsWith("v"))
            val version = tag.drop(1)
            if (versionRank(version) <= versionRank(installed)) return null
            val filename = apkFilename(version)
            val assets = json.getJSONArray("assets")
            val asset = (0 until assets.length()).map(assets::getJSONObject).single {
                it.optString("name") == filename && it.optString("state") == "uploaded"
            }
            val digest = asset.getString("digest")
            require(digest.startsWith("sha256:"))
            return UpdateRelease(version, asset.getLong("size"), digest.removePrefix("sha256:"),
                json.optString("body").take(16_384)).also {
                require(asset.getString("browser_download_url") == it.url)
            }
        }
    }
}

// Yogurt releases put English first and Traditional Chinese after a horizontal rule.
internal fun UpdateRelease.highlights(language: String): String {
    val sections = notes.replace("\r\n", "\n").split(Regex("(?m)^---[ \t]*$"), limit = 2)
    val text = if (language == "zh") sections.getOrNull(1)?.takeIf { it.isNotBlank() } ?: sections.first()
        else sections.first()
    return text.trim().replace("**", "").replace("`", "").replace(Regex("(?m)^- "), "• ")
}
