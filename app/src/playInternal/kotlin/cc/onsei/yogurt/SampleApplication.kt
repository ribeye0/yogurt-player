package cc.onsei.yogurt

import android.util.Log
import androidx.room.withTransaction
import cc.onsei.yogurt.data.model.WorkCredit
import cc.onsei.yogurt.data.model.WorkTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

private data class Sample(
    val videoId: String, val title: String, val channel: String, val script: String,
    val tags: List<String>, val illustration: String? = null, val voice: String? = null,
)

private val samples = listOf(
    Sample("Rs4tUNZ-GhQ", "甘やかし上手な義理の姉、看病・ハグはお手の物～双子の上のお姉ちゃん編～",
        "がびのお部屋-Gabi's room-", "がび", listOf("看病", "溺愛", "KU100", "バイノーラル"), illustration = "ぺんたごん"),
    Sample("iFJKoWjtDMI", "「お互いがぬいぐるみ役になって癒し合う」昔の約束を守りハグフレンドへ。数年後そこから先へ進みたい2人は…",
        "がびのお部屋-Gabi's room-", "がび", listOf("幼馴染", "両片想い", "ツンデレ", "KU100", "バイノーラル"), illustration = "びねつ"),
    Sample("2k3rl7Bx66o", "好きな人がいることがヤンデレ妹にバレて特大嫉妬…",
        "ココ・ショコラ ボイスCh.", "なるら", listOf("ヤンデレ", "妹", "ASMR", "バイノーラル"), voice = "ココショコラ"),
)

class SampleApplication : YogurtApplication() {
    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (sample in samples) {
                try {
                    install(sample)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("YogurtSamples", "Could not install sample ${sample.videoId}", e)
                }
            }
        }
    }

    private suspend fun install(sample: Sample) {
        val root = noBackupFilesDir.resolve("samples")
        val done = root.resolve(".${sample.videoId}.installed")
        if (done.exists()) return
        val folder = root.resolve(sample.videoId)
        val work = libraryRepository.publishAndImport(this, folder, sample.title) {
            if (!folder.isDirectory) {
                val staging = root.resolve(".${sample.videoId}.partial")
                if (!staging.isDirectory && !staging.mkdirs()) throw IOException("Cannot create sample folder")
                copyAsset(sample, "audio.m4a", staging.resolve("${sample.title}.m4a"))
                copyAsset(sample, "cover.jpg", staging.resolve("cover.jpg"))
                if (!staging.renameTo(folder)) throw IOException("Cannot publish sample")
            }
        }.getOrThrow()
        database.withTransaction {
            val dao = database.workMetadataDao()
            dao.addCredits(buildList {
                add(WorkCredit(work.id, sample.videoId, "youtube_video"))
                add(WorkCredit(work.id, sample.channel, "youtube_channel"))
                add(WorkCredit(work.id, sample.script, "scenario"))
                sample.illustration?.let { add(WorkCredit(work.id, it, "illustrator")) }
                sample.voice?.let { add(WorkCredit(work.id, it, "voice_actor")) }
            })
            dao.addTags(sample.tags.map { WorkTag(work.id, it) })
        }
        done.createNewFile()
    }

    private fun copyAsset(sample: Sample, name: String, file: File) {
        assets.open("samples/${sample.videoId}/$name").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }
}
