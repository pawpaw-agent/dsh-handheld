package com.dshhandheld.diag

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ArrayBlockingQueue

/**
 * 机内取证：把 App 自己的日志留在手机上，出问题时不用电脑也能看。
 *
 * ## 为什么必须自己记，而不是去读 logcat
 *
 * 1. READ_LOGS 是 signature|privileged 权限，普通应用读不到 logcat；
 * 2. logcat 只是内存环形缓冲，且系统 WebView 的 View.setRequestedFrameRate 会以极高频率刷屏；
 *    自己记才能保证隧道/连接/页面失败证据不被系统日志冲掉。
 *
 * ## 它怎么工作
 *
 * - [i] / [w] / [e] 同时走 android.util.Log（adb 行为完全不变）并记一份到内存；
 * - 内存是最近 [RING_CAP] 条的环形缓冲 —— 应用内诊断页的数据源；
 * - 后台 diag-log 线程把同样的行追加到 filesDir/diag.log，重启不丢；
 * - 单文件超过 [FILE_CAP] 时在运行期和启动时都会轮转成 diag.log.1（只留一代）；
 * - 未捕获异常（崩溃）通过 [installCrashHandler] 在主线程之外同步追加一条 E/CRASH 记录，
 *   下一次启动诊断页能直接看到异常栈；
 * - 所有进入环形缓冲/文件的文本在 [redact] 唯一收口打码 token/password/authorization/cookie；
 * - 单条超长日志会截断（[MAX_LOG_CHARS]），避免 WebView 长插件 URL/大 JSON 挤爆日志。
 *
 * 写入刻意不在调用线程做：队列满就丢弃并计数；诊断日志永远不该影响主流程。
 */
object DiagLog {
    private const val TAG = "DiagLog"
    private const val FILE_NAME = "diag.log"
    private const val RING_CAP = 600
    private const val FILE_CAP = 256 * 1024L
    private const val QUEUE_CAP = 4096
    private const val TAIL_BYTES = 48 * 1024
    private const val MAX_LOG_CHARS = 4000
    private const val MAX_CRASH_CHARS = 16000

    data class Entry(val ts: Long, val level: Char, val tag: String, val msg: String)

    private val clock: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

    private val ring = ArrayDeque<Entry>()
    private val queue = ArrayBlockingQueue<String>(QUEUE_CAP)

    @Volatile private var writer: Thread? = null
    @Volatile private var diskFailed = false
    @Volatile private var dir: File? = null
    @Volatile private var ringCleared = 0
    @Volatile private var crashHandlerInstalled = false
    private var dropped = 0

    /**
     * 上一次进程为什么没了（由 Application 在启动时填入）。
     * 数据来自系统落盘的 ApplicationExitInfo —— 那是唯一应用自己读得到的持久记录。
     */
    @Volatile var lastExitSummary: String? = null

    private fun line(e: Entry): String =
        clock.format(Instant.ofEpochMilli(e.ts)) + " " + e.level + "/" + e.tag + ": " + e.msg

    /** 由 Application.onCreate 调用一次。失败也只是退化成只有内存缓冲。 */
    fun init(filesDir: File) {
        if (writer != null) return
        dir = filesDir
        try {
            val f = File(filesDir, FILE_NAME)
            if (f.exists() && f.length() > FILE_CAP) rotate(f)
            val out = FileOutputStream(f, /* append = */ true).bufferedWriter()
            writer = Thread({ pump(out, f.length()) }, "diag-log").apply { isDaemon = true; start() }
        } catch (e: Exception) {
            // 用平台 Log 直写，避免走本类造成递归
            Log.w(TAG, "diag.log 打不开，只保留内存缓冲: " + e.message)
        }
    }

    private fun rotate(f: File) {
        val prev = File(f.parentFile, FILE_NAME + ".1")
        prev.delete()
        f.renameTo(prev)
    }

    private fun pump(initial: Writer, initialBytes: Long) {
        var out: Writer = initial
        var bytes = initialBytes
        try {
            while (true) {
                val first = queue.take()
                out.append(first).append('\n')
                bytes += first.length + 1
                // 批量：把此刻已排队的都写完再 flush。
                while (true) {
                    val more = queue.poll() ?: break
                    out.append(more).append('\n')
                    bytes += more.length + 1
                }
                out.flush()
                if (bytes >= FILE_CAP) {
                    // 运行期轮转：旧实现只在启动时检查，长会话里 diag.log 可以涨到远超上限。
                    runCatching { out.close() }
                    val base = dir
                    if (base != null) {
                        val f = File(base, FILE_NAME)
                        rotate(f)
                        out = FileOutputStream(f, /* append = */ true).bufferedWriter()
                        bytes = 0L
                        Log.i(TAG, "diag.log 运行期轮转（保留一代 diag.log.1）")
                    }
                }
            }
        } catch (_: InterruptedException) {
            runCatching { out.close() }
        } catch (e: Exception) {
            Log.w(TAG, "diag.log 写入中断: " + e.message)
            diskFailed = true
            writer = null
            runCatching { out.close() }
        }
    }

    private fun truncate(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max) + "…[日志截断，原始长度 " + text.length + "]"

    private fun record(level: Char, tag: String, msg: String) {
        val e = Entry(System.currentTimeMillis(), level, tag, truncate(redact(msg), MAX_LOG_CHARS))
        synchronized(ring) {
            if (ring.size >= RING_CAP) ring.removeFirst()
            ring.addLast(e)
        }
        if (writer != null && !queue.offer(line(e))) dropped++
    }

    // ── 凭据打码（唯一收口）──────────────────────────────────────────────

    /** dsh 浏览器 token：token= 后至少 16 个 base64url/点/横线/下划线字符。 */
    private val TOKEN_RE = Regex("""(?i)\btoken=[A-Za-z0-9_\-.]{16,}""")

    /** 常见凭据键值（password=… / password: … / cookie=…）（只用于日志文本，不改写 bean）。 */
    private val SECRET_RE = Regex("""(?i)\b(password|passwd|passphrase|secret|cookie)\s*[=:]\s*\S+""")

    /** Authorization 头（Bearer/Basic 等）整行打码到行尾。 */
    private val AUTH_RE = Regex("""(?i)\bauthorization\s*:\s*[^\n]+""")

    /** 把文本里的 token/cookie/password/authorization 打码（幂等）。 */
    fun redact(text: String): String {
        var t = text
        if (t.contains("token=")) t = TOKEN_RE.replace(t, "token=***")
        t = SECRET_RE.replace(t) { m -> m.groupValues[1] + "=***" }
        t = AUTH_RE.replace(t, "authorization: ***")
        return t
    }

    // ── 崩溃记录 ──────────────────────────────────────────────────────────

    /**
     * Install a process-wide uncaught exception handler that synchronously appends the Java
     * stack to diag.log before chaining to the platform handler. Call once after [init].
     */
    fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        val handler = Thread.UncaughtExceptionHandler { thread, tr ->
            runCatching { recordCrash(thread, tr) }
            if (prev != null) {
                prev.uncaughtException(thread, tr)
            } else {
                runCatching { Log.e("CRASH", "uncaught exception", tr) }
                android.os.Process.killProcess(android.os.Process.myPid())
                Runtime.getRuntime().halt(10)
            }
        }
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private fun recordCrash(thread: Thread, tr: Throwable) {
        val msg = truncate(
            redact("FATAL uncaught thread=" + thread.name + " " + Log.getStackTraceString(tr)),
            MAX_CRASH_CHARS
        )
        val e = Entry(System.currentTimeMillis(), 'E', "CRASH", msg)
        synchronized(ring) {
            if (ring.size >= RING_CAP) ring.removeFirst()
            ring.addLast(e)
        }
        // 崩溃时不能只排队（进程即将退出）：同步 append + flush 到 diag.log。
        val base = dir
        if (base != null) {
            runCatching {
                val f = File(base, FILE_NAME)
                FileOutputStream(f, /* append = */ true).bufferedWriter().use { w ->
                    w.append(line(e)).append('\n')
                    w.flush()
                }
            }
        }
        runCatching { Log.e("CRASH", msg) }
    }

    fun i(tag: String, msg: String) { val m = redact(msg); Log.i(tag, m); record('I', tag, m) }
    fun w(tag: String, msg: String) { val m = redact(msg); Log.w(tag, m); record('W', tag, m) }
    fun e(tag: String, msg: String) { val m = redact(msg); Log.e(tag, m); record('E', tag, m) }

    /** 平台 Log 的 Throwable 重载（少一个就是编译期才发现）。 */
    fun w(tag: String, msg: String, tr: Throwable) {
        val m = redact(msg); Log.w(tag, m, tr); record('W', tag, withTrace(m, tr))
    }
    fun e(tag: String, msg: String, tr: Throwable) {
        val m = redact(msg); Log.e(tag, m, tr); record('E', tag, withTrace(m, tr))
    }

    /** 堆栈并进同一条目（缩进续行），免得一行一条的日志看起来像是别人打的。 */
    private fun withTrace(msg: String, tr: Throwable): String =
        msg + " ← " + Log.getStackTraceString(tr).trimEnd().replace("\n", "\n    ")

    /** 内存环形缓冲（本次运行）的全部内容。 */
    fun snapshot(): String = synchronized(ring) {
        ring.joinToString("\n") { line(it) }
    }

    /** 环形缓冲的占用情况，给查看器做标题。 */
    fun stats(): String {
        val n = synchronized(ring) { ring.size }
        val cl = ringCleared
        val d = dropped
        return buildString {
            append("" + n + "/" + RING_CAP + " 条")
            if (cl > 0) append("，已清空过 " + cl + " 次")
            if (d > 0) append("，队列满丢弃 " + d + " 条")
            if (diskFailed) append("，**磁盘写入已中断**（IO 异常后不再写文件）")
        }
    }

    /** 日志文件大小/上限摘要，供诊断页确认轮转与容量状态。 */
    fun fileInfo(): String {
        val base = dir ?: return "（日志文件尚未初始化）"
        val cur = File(base, FILE_NAME)
        val prev = File(base, FILE_NAME + ".1")
        return "diag.log " + (cur.length() / 1024) + "KB / 上限 " + (FILE_CAP / 1024) + "KB" +
            "；diag.log.1 " + (prev.length() / 1024) + "KB；内存 " + RING_CAP + " 条，队列 " + QUEUE_CAP + " 条"
    }

    /**
     * 磁盘上的日志尾部（主要是上一次运行留下的；本次运行的在 snapshot 里）。
     * 两代都读并分段标注，避免崩溃后最需要的上一代不可见。
     */
    fun persistedTail(): String {
        val prev = dir?.let { File(it, FILE_NAME + ".1") }
        val prevText = prev?.takeIf { it.exists() && it.length() > 0L }?.let { readTail(it) }
        val cur = readTail(dir?.let { File(it, FILE_NAME) })
        return when {
            prevText.isNullOrBlank() -> cur
            cur.isBlank() -> "── 上一代（diag.log.1）──\n" + prevText
            else -> "── 上一代（diag.log.1）──\n" + prevText + "\n\n── 本次（diag.log）──\n" + cur
        }
    }

    private fun readTail(f: File?): String {
        if (f == null) return ""
        return try {
            if (!f.exists() || f.length() == 0L) return ""
            val len = f.length()
            if (len <= TAIL_BYTES) f.readText()
            else RandomAccessFile(f, "r").use { raf ->
                raf.seek(len - TAIL_BYTES)
                val buf = ByteArray(TAIL_BYTES)
                raf.readFully(buf)
                "…（文件较大，只显示最后 " + (TAIL_BYTES / 1024) + " KB）\n" + String(buf, Charsets.UTF_8)
            }
        } catch (e: Exception) {
            "（读取失败：" + e.message + "）"
        }
    }
}
