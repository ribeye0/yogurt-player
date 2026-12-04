package cc.onsei.yogurt.translation

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.DocumentsContract as Docs
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.subtitle.Cue
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class LongSubtitleExportTest {
    /** Measure only storage for a one-hour WAV, using the same 360 decoded windows in each run. */
    @Test fun compareOnGrantedFolder() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val treeArg = InstrumentationRegistry.getArguments().getString("sidecarTestTree")
        assumeNotNull(treeArg)
        val tree = Uri.parse(treeArg)
        val resolver = context.contentResolver
        val root = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))
        val folder = requireNotNull(Docs.createDocument(resolver, root, Docs.Document.MIME_TYPE_DIR, "export-test-${UUID.randomUUID()}"))
        val checkpoint = File.createTempFile("long-export", ".json", context.cacheDir)
        try {
            val task = SubtitleTask.CHINESE
            for (batched in listOf(false, true)) {
                val audio = requireNotNull(Docs.createDocument(resolver, folder, "audio/wav", "hour-$batched.wav"))
                // A sparse, seekable PCM WAV with a valid one-hour timeline.
                val bytes = 3600 * 8000 * 2
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
                    .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
                    .put("data".toByteArray()).putInt(bytes)
                resolver.openFileDescriptor(audio, "rw")!!.use { fd ->
                    android.system.Os.write(fd.fileDescriptor, header.array(), 0, 44)
                    android.system.Os.ftruncate(fd.fileDescriptor, bytes + 44L)
                }
                val dir = requireNotNull(subtitleDirectory(context, audio, task))
                var exports = 0
                var written = 0L
                val counting = object : SubtitleDirectory by dir {
                    override fun write(text: String) {
                        dir.write(text)
                        exports++
                        written += text.toByteArray().size
                    }
                }
                val windows = List(360) { Window(it * 1000, (it + 1) * 1000) }
                val saved = Checkpoint(plan = windows, durationMs = 3600000)
                val cache = TranslationCache(checkpoint)
                cache.delete()
                val store = GeneratedSubtitleStore(cache, task, counting)
                val start = SystemClock.elapsedRealtime()
                var halfway = 0L
                for ((index, window) in windows.withIndex()) {
                    saved.windows[window] = listOf(Cue(index * 10.0, index * 10.0 + 9, "測試字幕 $index"))
                    saved.complete = index == windows.lastIndex
                    if (batched) store.saveProgress(saved) else store.save(saved)
                    if (index == 179) halfway = SystemClock.elapsedRealtime()
                    if (batched && index == 2) {
                        assertEquals(3, cache.read().windows.size)
                        assertEquals(1, GeneratedVtt.decode(task, dir.read()!!).windows.size)
                        store.flush()
                        assertEquals(3, GeneratedVtt.decode(task, dir.read()!!).windows.size)
                    }
                }
                store.flush()
                val end = SystemClock.elapsedRealtime()
                assertNull(store.issue)
                assertEquals(saved, GeneratedVtt.decode(task, dir.read()!!))
                assertEquals(saved, cache.read())
                inst.sendStatus(0, Bundle().apply {
                    putString("exportBench", "batched=$batched totalMs=${end-start} secondHalfMs=${end-halfway} exports=$exports bytes=$written")
                })
            }
        } finally { checkpoint.delete(); Docs.deleteDocument(resolver, folder) }
    }
}
