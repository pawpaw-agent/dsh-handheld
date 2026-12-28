package com.dshhandheld.diag

import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalTest {
    @get:Rule val temp = TemporaryFolder()

    private fun record(value: String) = (value + "\n").toByteArray()

    @Test(timeout = 5000) fun unwrittenEvictionsCountButPersistedOnesDoNot() {
        val buffer = JournalBuffer(maxEntries = 2, maxBytes = 8)
        buffer.add("一")
        buffer.add("二")
        buffer.add("三")
        assertEquals(listOf("二\n", "三\n"), buffer.takeBatch().map { it.decodeToString() })
        buffer.add("四四")
        assertEquals("四四\n", buffer.takeBatch().single().decodeToString())
        assertTrue(buffer.report().contains("积压丢弃 1"))
        assertFalse(buffer.report().contains("三"))
    }

    @Test(timeout = 10000) fun simultaneousProducersAndConsumerKeepEveryRecordOnceInOrder() {
        val buffer = JournalBuffer(maxEntries = 2000)
        val executor = Executors.newFixedThreadPool(5)
        try {
            val consumer = executor.submit<List<String>> {
                val result = mutableListOf<String>()
                while (result.size < 2000) {
                    buffer.takeBatch().mapTo(result) { it.decodeToString().trimEnd() }
                }
                result
            }
            val jobs = (1..4).map { worker ->
                executor.submit { repeat(500) { buffer.add("$worker:$it") } }
            }
            jobs.forEach { it.get() }
            val lines = consumer.get(5, TimeUnit.SECONDS)
            assertEquals(2000, lines.toSet().size)
            assertEquals(lines, buffer.report().lines().drop(1).dropLast(1))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun rotatesBeforeCrossingExactUtf8LimitEvenWithinOneBatch() {
        val store = JournalFiles(temp.root, limit = 8)
        store.append(listOf("一", "二", "三", "四", "五").map(::record))
        assertEquals("三\n四\n", File(temp.root, "diag.log.1").readText())
        assertEquals("五\n", File(temp.root, "diag.log").readText())
        assertEquals("三\n四\n五", store.history())
        assertEquals("四\n五", store.history(8))
        assertEquals("五", store.history(7))
        assertEquals("", store.history(2))
    }

    @Test fun productionSizeJournalStaysBoundedUnderSustainedMultibyteWrites() {
        val store = JournalFiles(temp.root)
        val line = record("压测🔎".repeat(100))
        repeat(20) { store.append(List(70) { line }) }
        val cur = File(temp.root, "diag.log")
        val prev = File(temp.root, "diag.log.1")
        for (file in listOf(cur, prev)) {
            assertTrue(file.length() in 1L..256L * 1024)
            assertEquals(0L, file.length() % line.size)
        }
        assertTrue(prev.length() + line.size > 256 * 1024)
        val history = store.history()
        assertFalse(history.contains('\uFFFD'))
        assertTrue(history.toByteArray().size <= 48 * 1024)
    }

    @Test fun restartPicksUpActualSizeAndPreservesOriginalOnRotationFailure() {
        val cur = temp.newFile("diag.log").apply { writeText("旧\n") }
        val store = JournalFiles(temp.root, limit = 5)
        val blocked = temp.newFolder("diag.log.1")
        assertThrows(IOException::class.java) { store.append(listOf(record("新"))) }
        assertEquals("旧\n", cur.readText())
        assertTrue(blocked.delete())
        store.append(listOf(record("新")))
        assertEquals("旧\n新", store.history())
    }

    @Test fun startupSnapshotSeparatesOldAndNewAndMasksLegacyCredentials() {
        val store = JournalFiles(temp.root)
        store.append(listOf(record("old ?ToKeN=x&ok=true")))
        val history = store.history()
        store.append(listOf(record("new")))
        assertEquals("old ?ToKeN=***&ok=true", history)
        assertFalse(history.contains("new"))
    }

    @Test fun lastCompleteCrashSurvivesPartialReplacementAndContinuousRotation() {
        val store = JournalFiles(temp.root, limit = 16)
        store.writeCrash("E/CRASH: first")
        store.writeCrash("E/CRASH: second\n    at app.Main")
        temp.newFile("diag.crash.tmp").writeText("partial")
        store.append(List(500) { record("event $it") })
        val restarted = JournalFiles(temp.root)
        assertEquals("E/CRASH: second\n    at app.Main", restarted.lastCrash())
        assertFalse(restarted.history().contains("CRASH"))
    }
}
