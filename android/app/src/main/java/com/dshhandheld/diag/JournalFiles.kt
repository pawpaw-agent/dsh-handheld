package com.dshhandheld.diag

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Normal log files have a single owner (the background writer). The crash path
 * has its own file and never waits for that writer or the in-memory timeline.
 */
internal class JournalFiles(dir: File, private val limit: Int = 256 * 1024) {
    private val current = File(dir, "diag.log")
    private val previous = File(dir, "diag.log.1")
    private val crash = File(dir, "diag.crash")
    private val staging = File(dir, "diag.crash.tmp")

    fun writeCrash(line: String) {
        FileOutputStream(staging).use { out ->
            out.write(line.toByteArray())
            out.fd.sync()
        }
        replace(staging, crash)
    }

    private fun replace(source: File, target: File) {
        // Same private directory on Android. Never delete the old generation first.
        Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun append(batch: List<ByteArray>) {
        var i = 0
        var size = current.length()
        while (i < batch.size) {
            require(batch[i].size <= limit)
            if (size + batch[i].size > limit) {
                replace(current, previous)
                size = 0
            }
            FileOutputStream(current, true).buffered().use { out ->
                while (i < batch.size && size + batch[i].size <= limit) {
                    out.write(batch[i])
                    size += batch[i++].size
                }
            }
        }
    }

    fun usage(): String = "diag.log ${current.length()} B，上一代 ${previous.length()} B（每代上限 $limit B）"

    // Called once before the first batch. Never re-export this run as historical evidence.
    fun history(budget: Int = 48 * 1024): String {
        val remaining = (budget - current.length()).coerceAtLeast(0).toInt()
        val before = tail(previous, remaining)
        val recent = tail(current, budget)
        return LogText.redact(listOf(before, recent).filter { it.isNotBlank() }.joinToString("\n"))
    }

    fun lastCrash(): String = LogText.redact(tail(crash, 96 * 1024))

    private fun tail(file: File, budget: Int): String {
        if (budget == 0 || !file.exists()) return ""
        return RandomAccessFile(file, "r").use { input ->
            val size = input.length()
            val offset = (size - budget).coerceAtLeast(0)
            // Include the preceding byte so an exact line boundary does not lose a record.
            val start = if (offset == 0L) 0L else offset - 1
            input.seek(start)
            val bytes = ByteArray((size - start).toInt())
            input.readFully(bytes)
            val first = if (offset == 0L) 0 else {
                val lf = bytes.indexOf(10.toByte())
                if (lf < 0) return ""
                lf + 1
            }
            String(bytes, first, bytes.size - first, Charsets.UTF_8).trimEnd()
        }
    }
}
