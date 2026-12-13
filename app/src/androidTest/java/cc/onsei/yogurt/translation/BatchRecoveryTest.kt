package cc.onsei.yogurt.translation

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class BatchRecoveryTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "test-subtitle-recovery.db"
    private val work = Work("recovery", "Recovery fixture")
    private val tracks = (1L..6).map { Track(id = it, workId = work.id, title = "Track $it",
        trackNumber = it.toInt(), fileUri = "file:///test/$it.wav") }

    @Test fun modelDownloadResumesTheOriginalTrackAfterCoordinatorRestart() = runBlocking {
        val db = YogurtDatabase.open(app, "model-wait-test.db")
        val first = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val second = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val model = CompletableDeferred<Unit>()
        val attempt = CompletableDeferred<Long>()
        val visited = mutableListOf<Long>()
        fun coordinator(scope: CoroutineScope) = WorkSubtitleBatch(db, scope, { model.isCompleted },
            { attempt.complete(it) }, { true }, awaitInstalled = { spec ->
                assertEquals(SubtitleModelSpec.JA_51M_Q6_K, spec)
                model.await()
            }) { track, _, _ -> visited.add(track.id) }
        try {
            db.workDao().insertWork(work)
            db.trackDao().insertTracks(tracks)
            withTimeout(10000) {
                val batch = coordinator(first)
                batch.state.first { it.ready }
                batch.start(work, listOf(tracks[2]), SubtitleTask.JAPANESE, SubtitleModelSpec.JA_51M_Q6_K).join()
                assertFalse(attempt.isCompleted)
                first.coroutineContext.job.cancelAndJoin()
                val recovered = coordinator(second)
                assertFalse(recovered.state.first { it.waitingModel != null }.showRecovery)
                // A second request cannot replace the track reserved before the download.
                recovered.start(work, listOf(tracks[0]), SubtitleTask.CHINESE).join()
                model.complete(Unit)
                recovered.run(attempt.await())
                assertEquals(listOf(tracks[2].id), visited)
                assertNull(db.subtitleBatchDao().load())
            }
        } finally {
            first.cancel(); second.cancel(); db.close(); app.deleteDatabase("model-wait-test.db")
        }
    }

    @Test fun interruptionIsDiagnosedOnceAndDismissalDoesNotDiscardTheQueue() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val dao = db.subtitleBatchDao()
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var queries = 0
        var attempt = 0L
        val visited = mutableListOf<Long>()
        suspend fun create() = WorkSubtitleBatch(db, scope, { true }, { attempt = it }, { true },
            exitReason = { pid, since ->
                assertEquals(android.os.Process.myPid(), pid)
                assertTrue(since in 1..System.currentTimeMillis())
                queries++
                SubtitleInterruption.MEMORY
            }) { track, _, _ -> visited.add(track.id) }.also { it.state.first { job -> job.ready } }
        suspend fun restart(): WorkSubtitleBatch {
            scope.coroutineContext.job.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            return create()
        }
        try {
            withTimeout(10000) {
                db.workDao().insertWork(work)
                db.trackDao().insertTracks(tracks)
                create().start(work, listOf(tracks[1]), SubtitleTask.JAPANESE).join()
                val restored = restart()
                assertTrue(restored.state.value.showRecovery)
                assertEquals(SubtitleInterruption.MEMORY, restored.state.value.interruption)
                withContext(Dispatchers.Main) { restored.dismissRecovery() }
                while (dao.load()!!.record.recoveryPending) delay(10)
                val dismissed = restart()
                assertFalse(dismissed.state.value.showRecovery)
                assertTrue(dismissed.state.value.resumable)
                assertEquals(SubtitleInterruption.MEMORY, dismissed.state.value.interruption)
                dismissed.resume().join()
                withContext(Dispatchers.Main) { dismissed.pause() }
                while (dao.load()!!.record.attemptPid != null) delay(10)
                val paused = restart()
                assertFalse(paused.state.value.showRecovery)
                assertNull(paused.state.value.interruption)
                assertEquals(1, queries)
                paused.resume().join()
                withContext(Dispatchers.Main) { paused.run(attempt) }
                assertEquals(listOf(tracks[1].id), visited)
                assertNull(dao.load())
            }
        } finally { scope.cancel(); db.close() }
    }

    @Test fun serviceStartFailureAndTimeoutAreRecoverableAndIgnoreStaleCallbacks() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var attempt = 0L
        val batch = WorkSubtitleBatch(db, scope, { true }, {
            if (attempt == 0L) { attempt = it; throw IllegalStateException("not allowed") }
            attempt = it
        }, { true }) { _, _, _ -> }
        try {
            withTimeout(10000) {
                db.workDao().insertWork(work)
                db.trackDao().insertTracks(tracks)
                batch.start(work, tracks, SubtitleTask.CHINESE).join()
                assertEquals(SubtitleInterruption.START_DENIED, batch.state.value.interruption)
                assertTrue(batch.state.value.showRecovery)
                val denied = attempt
                batch.resume().join()
                withContext(Dispatchers.Main) {
                    batch.interrupted(denied, SubtitleInterruption.SERVICE_STOPPED)
                    assertTrue(batch.state.value.running)
                    assertNull(batch.state.value.interruption)
                    batch.interrupted(attempt, SubtitleInterruption.TIME_LIMIT)
                    batch.interrupted(attempt, SubtitleInterruption.SERVICE_STOPPED)
                }
                assertEquals(SubtitleInterruption.TIME_LIMIT, batch.state.value.interruption)
                assertTrue(batch.state.value.resumable)
                while (db.subtitleBatchDao().load()!!.record.interruption != "TIME_LIMIT") delay(10)
                batch.resume().join()
                withContext(Dispatchers.Main) { batch.run(attempt) }
                assertNull(db.subtitleBatchDao().load())
            }
        } finally { scope.cancel(); db.close() }
    }

    /** Optional phases allow adb to force-stop the application between the two halves. */
    @Test fun resumesOnlySelectedUnfinishedTracks() = runBlocking {
        val phase = InstrumentationRegistry.getArguments().getString("recoveryPhase")
        if (phase != "recover") {
            app.deleteDatabase(dbName)
            withCoordinator(beforeRestart = true)
        }
        if (phase != "prepare") {
            try { withCoordinator(beforeRestart = false) } finally { app.deleteDatabase(dbName) }
        }
    }

    @Test fun retriesOnlyExportWithNoModelInstalled() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val folder = java.nio.file.Files.createTempDirectory(app.filesDir.toPath(), "export-retry").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val audio = folder.resolve("track.wav").apply { createNewFile() }
        val track = tracks.first().copy(fileUri = android.net.Uri.fromFile(audio).toString())
        val task = SubtitleTask.CHINESE
        val cache = TranslationCache(app.noBackupFilesDir.resolve("${task.cacheDirectory}/${subtitleKey(track)}.json"))
        val file = folder.resolve("sub/track.wav.zh.vtt")
        try {
            db.workDao().insertWork(work)
            db.trackDao().insertTrack(track)
            val generator = TrackSubtitleGenerator(app)
            cache.save(Checkpoint(complete = true, plan = emptyList()))
            file.parentFile!!.mkdirs()
            file.writeText("preserve this third-party subtitle")
            val attempts = kotlinx.coroutines.channels.Channel<Long>(2)
            var modelReady = true
            val batch = WorkSubtitleBatch(db, scope, { modelReady }, { attempts.trySend(it) }, { true }) { t, lang, progress ->
                generator.generate(t, lang, folder.resolve("absent-model"), { 0L }) { _, _, issue -> progress(0, 0, issue) }
            }
            withTimeout(10000) {
                batch.start(work, listOf(track), task).join()
                withContext(Dispatchers.Main) { batch.run(attempts.receive()) }
                assertTrue(batch.state.value.resumable)
                assertEquals(listOf(track.title), batch.state.value.exportPending)
                assertEquals("preserve this third-party subtitle", file.readText())
                file.renameTo(folder.resolve("original.vtt"))
                modelReady = false
                batch.resume().join()
                withContext(Dispatchers.Main) { batch.run(attempts.receive()) }
                assertFalse(batch.state.value.resumable)
                assertTrue(batch.state.value.exportPending.isEmpty())
                assertTrue(GeneratedVtt.decode(task, file.readText()).complete)
            }
        } finally { scope.cancel(); db.close(); cache.delete(); folder.deleteRecursively() }
        Unit
    }

    private suspend fun withCoordinator(beforeRestart: Boolean) {
        val db = YogurtDatabase.open(app, dbName)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val attempt = CompletableDeferred<Long>()
        val enteredFourth = CompletableDeferred<Unit>()
        val visited = mutableListOf<Long>()
        try {
            if (beforeRestart) {
                db.workDao().insertWork(work)
                db.trackDao().insertTracks(tracks)
            }
            val batch = WorkSubtitleBatch(db, scope, { true }, { attempt.complete(it) }, { true },
                exitReason = { pid, since -> interruptedProcess(app, pid, since) }) { track, language, _ ->
                assertEquals(SubtitleTask.JAPANESE, language)
                visited.add(track.id)
                if (beforeRestart && track.id == 4L) {
                    enteredFourth.complete(Unit)
                    awaitCancellation()
                }
            }
            withTimeout(10000) {
                val restored = batch.state.first { it.ready }
                if (beforeRestart) batch.start(work, tracks.filter { it.id % 2 == 0L }, SubtitleTask.JAPANESE).join()
                else {
                    assertEquals(BatchPhase.PAUSED, restored.phase)
                    assertTrue(restored.showRecovery)
                    assertNotNull(restored.interruption)
                    if (android.os.Build.VERSION.SDK_INT < 30) {
                        assertEquals(SubtitleInterruption.UNKNOWN, restored.interruption)
                    }
                    assertEquals(1, restored.processed)
                    assertEquals(setOf(2L,4L,6L), restored.trackIds)
                    assertFalse(attempt.isCompleted)
                    batch.resume().join()
                }
                val id = attempt.await()
                val worker = scope.launch { batch.run(id) }
                if (beforeRestart) {
                    enteredFourth.await()
                    if (InstrumentationRegistry.getArguments().getString("recoveryPhase") == "live") {
                        InstrumentationRegistry.getInstrumentation().sendStatus(1,
                            android.os.Bundle().apply { putString("stream", "ENTERED_FOURTH_TRACK") })
                        awaitCancellation()
                    }
                    worker.cancelAndJoin()
                    assertEquals(listOf(2L,4L), visited)
                } else {
                    worker.join()
                    assertEquals(listOf(4L,6L), visited)
                    assertEquals(BatchPhase.FINISHED, batch.state.value.phase)
                    assertNull(db.subtitleBatchDao().load())
                }
            }
        } finally { scope.cancel(); db.close() }
    }
}
