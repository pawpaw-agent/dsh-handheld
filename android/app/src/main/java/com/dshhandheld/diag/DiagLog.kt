package com.dshhandheld.diag

import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Android adapter. Neither callers nor the diagnostics bridge read the journal files. */
object DiagLog {
    private val buffer = JournalBuffer()
    private val crashing = AtomicBoolean()
    @Volatile private var files: JournalFiles? = null
    @Volatile private var history = "（正在读取）"
    @Volatile private var lastCrash = ""
    @Volatile private var diskStatus = "尚未写入"
    @Volatile var lastExitSummary: String? = null

    @Synchronized fun init(filesDir: File) {
        if (files != null) return
        val store = JournalFiles(filesDir)
        files = store
        installCrashHandler(store)
        Thread({ pump(store) }, "diag-log").apply { isDaemon = true; start() }
    }

    private fun pump(store: JournalFiles) {
        lastCrash = runCatching { store.lastCrash() }.getOrDefault("（崩溃记录读取失败）")
        history = runCatching { store.history() }.getOrDefault("（历史日志读取失败）")
        var failedBatches = 0L
        while (true) {
            val batch = try { buffer.takeBatch() } catch (_: InterruptedException) { return }
            try {
                store.append(batch)
                diskStatus = store.usage() + if (failedBatches == 0L) "" else "；已恢复，累计失败 $failedBatches 批"
            } catch (e: Exception) {
                // A failed flush can be partial. Do not replay and duplicate it or spin on ENOSPC.
                failedBatches++
                diskStatus = "磁盘写入失败 ${e.javaClass.simpleName}（累计 $failedBatches 批，下批重试）"
            }
        }
    }

    private fun installCrashHandler(store: JournalFiles) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (crashing.compareAndSet(false, true)) {
                runCatching {
                    val text = LogText.message("thread=${thread.name} ${error.stackTraceToString()}", 16000)
                    store.writeCrash(LogText.line('E', "CRASH", text))
                    Log.e("CRASH", text)
                }
            }
            if (previous != null) previous.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                Runtime.getRuntime().halt(10)
            }
        }
    }

    fun redact(text: String): String = LogText.redact(text)

    fun i(tag: String, msg: String) = emit('I', tag, msg)
    fun w(tag: String, msg: String, tr: Throwable? = null) = emit('W', tag, msg, tr)
    fun e(tag: String, msg: String, tr: Throwable? = null) = emit('E', tag, msg, tr)

    private fun emit(level: Char, tag: String, msg: String, tr: Throwable? = null) {
        val safe = LogText.message(if (tr == null) msg else "$msg ← ${tr.stackTraceToString()}")
        buffer.add(LogText.line(level, tag, safe))
        when (level) {
            'E' -> Log.e(tag, safe)
            'W' -> Log.w(tag, safe)
            else -> Log.i(tag, safe)
        }
    }

    fun report(): String = buildString {
        appendLine("── 系统退出记录 ──")
        appendLine(lastExitSummary ?: "（无记录，或系统低于 Android 11）")
        val crash = lastCrash
        if (crash.isNotBlank()) {
            appendLine("\n── 最近一次 Java 崩溃（不一定是上次退出）──")
            appendLine(crash)
        }
        appendLine("\n── 日志存储 ──")
        appendLine(diskStatus)
        appendLine()
        append(buffer.report())
        val past = history
        if (past.isNotBlank()) {
            appendLine("\n── 本次启动之前（最近 48 KiB）──")
            appendLine(past)
        }
    }
}
