package com.dshhandheld.diag

import java.util.concurrent.ArrayBlockingQueue

/** One bounded timeline, not an in-memory log plus a second backlog of strings.
 * The writer takes references to the unwritten suffix, then releases the lock before I/O.
 * Evicting an unwritten record counts as a disk drop, not a normal history eviction.
 */
internal class JournalBuffer(
    private val maxEntries: Int = 600,
    private val maxBytes: Int = 96 * 1024,
) {
    private val entries = ArrayDeque<ByteArray>()
    private val wakeup = ArrayBlockingQueue<Unit>(1)
    private var bytes = 0
    private var pending = 0
    private var dropped = 0L

    @Synchronized fun add(line: String) {
        val record = (line + "\n").toByteArray()
        if (record.size > maxBytes) {
            dropped++
            return
        }
        while (entries.size >= maxEntries || bytes + record.size > maxBytes) {
            if (pending == entries.size) {
                pending--
                dropped++
            }
            bytes -= entries.removeFirst().size
        }
        entries.addLast(record)
        bytes += record.size
        pending++
        wakeup.offer(Unit)
    }

    fun takeBatch(): List<ByteArray> {
        wakeup.take()
        return synchronized(this) {
            // Another producer could signal between take() and acquiring this lock.
            wakeup.clear()
            entries.takeLast(pending).also { pending = 0 }
        }
    }

    fun report(): String {
        val (lines, status) = synchronized(this) {
            entries.toList() to "${entries.size}/$maxEntries 条，$bytes/$maxBytes B，待写 $pending，积压丢弃 $dropped"
        }
        return buildString {
            appendLine("── 本次运行（$status）──")
            lines.forEach { append(it.toString(Charsets.UTF_8)) }
        }
    }
}
