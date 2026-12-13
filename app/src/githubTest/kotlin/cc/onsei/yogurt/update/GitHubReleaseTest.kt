package cc.onsei.yogurt.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GitHubReleaseTest {
    private val release = UpdateRelease("0.10.0", 300, "ab".repeat(32))
    private val asset = JSONObject().put("name", release.filename).put("state", "uploaded")
        .put("size", release.size).put("browser_download_url", release.url).put("digest", "sha256:${release.sha256}")
    private val metadata = JSONObject().put("tag_name", "v0.10.0").put("draft", false)
        .put("prerelease", false).put("assets", JSONArray().put(asset))

    @Test fun onlyNewerStableReleasesAreOffered() {
        assertEquals(release, GitHubRelease.parse(metadata, "0.9.99"))
        assertEquals(release, UpdateRelease.decode(release.encode()))
        assertNull(GitHubRelease.parse(metadata, "0.10.0"))
        assertNull(GitHubRelease.parse(metadata, "1.0.0"))
        assertNull(GitHubRelease.parse(metadata.put("prerelease", true), "0.1.0"))
        assertNull(GitHubRelease.parse(metadata.put("prerelease", false).put("draft", true), "0.1.0"))
    }

    @Test fun notesAreLocalizedAndSurviveRestart() {
        val notes = "- **New** controls\r\n\r\n---\r\n\r\n- `新增`控制項"
        val update = requireNotNull(GitHubRelease.parse(metadata.put("body", notes), "0.1.0"))
        assertEquals("• New controls", update.highlights("en"))
        assertEquals("• New controls", update.highlights("ja"))
        assertEquals("• 新增控制項", update.highlights("zh"))
        assertEquals(update, UpdateRelease.decode(update.encode()))
        assertEquals("One section", update.copy(notes = "One section").highlights("zh"))
    }

    @Test fun pendingDownloadsFromBeforeRemindersStillDecode() {
        val old = JSONObject(release.encode()).apply { remove("notes") }
        assertEquals(release, UpdateRelease.decode(old.toString()))
    }

    @Test fun rejectsIncompleteOrUnexpectedDownloads() {
        asset.put("state", "starter")
        assertThrows(NoSuchElementException::class.java) { GitHubRelease.parse(metadata, "0.1.0") }
        asset.put("state", "uploaded").put("browser_download_url", "https://example.org/file.apk")
        assertThrows(IllegalArgumentException::class.java) { GitHubRelease.parse(metadata, "0.1.0") }
        asset.put("browser_download_url", release.url).put("digest", "sha256:ab")
        assertThrows(IllegalArgumentException::class.java) { GitHubRelease.parse(metadata, "0.1.0") }
    }

    @Test fun oldVersionsCanSkipStraightToTheLatestSingleApk() {
        for (installed in listOf("0.1.0", "0.1.1", "0.1.2")) {
            assertEquals("Yogurt-v0.10.0.apk", GitHubRelease.parse(metadata, installed)?.filename)
        }
        asset.put("name", "Yogurt-v0.10.0-arm64-v8a.apk")
        assertThrows(NoSuchElementException::class.java) { GitHubRelease.parse(metadata, "0.1.1") }
    }
}
