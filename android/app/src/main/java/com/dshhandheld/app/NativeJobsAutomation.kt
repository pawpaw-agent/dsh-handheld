package com.dshhandheld.app

/*
 * 原生 Jobs 面板（会话后台任务）与自动化任务全屏页（schedule 系列 RPC）。
 * UI 对齐手机端 dsh web：浅色为主、深色兼容（LocalDshPalette.current），
 * 全屏面板/页面，圆角 12/16/20，点击热区尽量 >= 44dp，输入框 16sp。
 */

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.dsh_core.DshStream
import uniffi.dsh_core.DshStreamEvent
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

// ── Jobs 数据模型 ─────────────────────────────────────────────────────────

internal data class NativeJobView(
    val id: String,
    val kind: String,
    val label: String,
    val status: String,
    val progress: String? = null,
    val detail: String? = null,
    val exitCode: Int? = null,
    val startedAt: Long = 0L,
    val finishedAt: Long? = null,
    val outputTotal: Int = 0,
    val outputEarliest: Int = 0,
) {
    val live: Boolean get() = status == "running" || status == "stopping"
}

/** 后台任务搜索：id/kind/label/status/进度/详情/状态中文标签任一包含查询（忽略大小写）；空查询返回全部。 */
internal fun filterJobViews(jobs: List<NativeJobView>, query: String): List<NativeJobView> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return jobs
    return jobs.filter { job ->
        listOf(job.id, job.kind, job.label, job.status, job.progress.orEmpty(), job.detail.orEmpty(), jobStatusLabel(job, effectiveJobStatus(job)))
            .any { it.lowercase().contains(needle) }
    }
}

private fun jobStr(obj: JSONObject?, key: String): String {
    if (obj == null || !obj.has(key) || obj.isNull(key)) return ""
    return obj.optString(key, "").trim()
}

private fun jobLongOrNull(obj: JSONObject?, key: String): Long? {
    if (obj == null || !obj.has(key) || obj.isNull(key)) return null
    val raw = obj.opt(key)
    return when (raw) {
        is Number -> raw.toLong()
        is String -> raw.trim().toLongOrNull()
        else -> null
    }
}

private fun jobIntOrNull(obj: JSONObject?, key: String): Int? = jobLongOrNull(obj, key)?.toInt()

private fun parseNativeJob(obj: JSONObject?): NativeJobView? {
    if (obj == null) return null
    val id = jobStr(obj, "id")
    if (id.isEmpty()) return null
    val output = obj.optJSONObject("output")
    val progress = jobStr(obj, "progress")
    val detail = jobStr(obj, "detail")
    return NativeJobView(
        id = id,
        kind = jobStr(obj, "kind"),
        label = jobStr(obj, "label").ifEmpty { id },
        status = jobStr(obj, "status").ifEmpty { "running" },
        progress = progress.takeIf { it.isNotEmpty() },
        detail = detail.takeIf { it.isNotEmpty() },
        exitCode = jobIntOrNull(obj, "exitCode"),
        startedAt = jobLongOrNull(obj, "startedAt") ?: 0L,
        finishedAt = jobLongOrNull(obj, "finishedAt"),
        outputTotal = jobIntOrNull(output, "total") ?: 0,
        outputEarliest = jobIntOrNull(output, "earliest") ?: 0,
    )
}

private fun parseJobRows(frame: JSONObject): List<NativeJobView> {
    val arr = frame.optJSONArray("jobs") ?: return emptyList()
    val out = ArrayList<NativeJobView>(arr.length())
    for (i in 0 until arr.length()) {
        parseNativeJob(arr.optJSONObject(i))?.let { out += it }
    }
    return out
}

private fun jobStatusLabel(job: NativeJobView, effectiveStatus: String = job.status): String = when (effectiveStatus) {
    "running" -> "运行中"
    "stopping" -> "正在停止"
    "completed" -> "已完成"
    "killed" -> "已取消"
    "failed" -> "已失败"
    else -> effectiveStatus
}

private fun effectiveJobStatus(job: NativeJobView): String =
    if (job.status == "completed" && job.exitCode != null && job.exitCode != 0) "failed" else job.status

private fun pad2(value: Int): String = if (value < 10) "0$value" else "$value"

/** 运行中计时：m:ss，超过一小时 h:mm:ss。 */
private fun formatJobElapsed(now: Long, startedAt: Long): String {
    val totalSeconds = if (startedAt <= 0L) 0L else maxOf(0L, (now - startedAt) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) "$hours:${pad2(minutes.toInt())}:${pad2(seconds.toInt())}" else "${minutes}:${pad2(seconds.toInt())}"
}

/** 已结束任务的相对时间（过去）。 */
private fun formatPastRelative(at: Long, now: Long): String {
    val diff = maxOf(0L, now - at)
    val seconds = diff / 1000L
    return when {
        seconds < 5 -> "刚刚"
        seconds < 60 -> "${seconds}秒前"
        seconds < 3600 -> "${seconds / 60}分钟前"
        seconds < 86400 -> "${seconds / 3600}小时前"
        else -> "${seconds / 86400}天前"
    }
}

private fun jobStatusTimeSummary(job: NativeJobView, now: Long): String {
    val effective = effectiveJobStatus(job)
    val parts = ArrayList<String>()
    parts += jobStatusLabel(job, effective)
    if (job.live) {
        job.progress?.let { if (it.isNotBlank()) parts += it }
        parts += "已运行 ${formatJobElapsed(now, job.startedAt)}"
    } else {
        val detail = job.detail
        when {
            !detail.isNullOrBlank() -> parts += detail
            effective == "failed" && job.exitCode != null -> parts += "退出码 ${job.exitCode}"
            job.exitCode != null && job.exitCode != 0 -> parts += "退出码 ${job.exitCode}"
        }
        val endAt = job.finishedAt ?: job.startedAt
        if (endAt > 0L) parts += formatPastRelative(endAt, now)
    }
    return parts.joinToString(" · ")
}

// ── Schedule 数据模型 ─────────────────────────────────────────────────────

private data class NativeScheduleEntry(
    val id: String,
    val kind: String,
    val title: String,
    val prompt: String,
    val status: String,
    val scheduledAt: String,
    val updatedAt: String? = null,
    val createdAt: String? = null,
    val time: String? = null,
    val timeZone: String? = null,
    val everySeconds: Long? = null,
    val afterSeconds: Long? = null,
    val weekdays: List<Int> = emptyList(),
    val expression: String? = null,
    val rrule: String? = null,
    val targetKind: String = "new_once",
    val targetSessionId: String? = null,
    val targetCwd: String? = null,
    val targetAgentPreset: String? = null,
    val executionActive: Boolean = false,
    val deliveryFloorEndsAt: String? = null,
    val lastDeliveryTargetSessionId: String? = null,
    val lastDeliveryDeliveredAt: String? = null,
    val lastDeliveryMessageId: String? = null,
    val lastDeliveryScheduledAt: String? = null,
    val lastDeliveryPrompt: String? = null,
) {
    /** 下一次计划运行（Host 的 deliveryFloorEndsAt 若晚于 scheduledAt 则取它，不本地猜测）。 */
    val nextRunAt: String
        get() {
            val floor = deliveryFloorEndsAt
            if (!floor.isNullOrBlank()) {
                val a = parseIsoMillis(floor)
                val b = parseIsoMillis(scheduledAt)
                if (a != null && (b == null || a > b)) return floor
            }
            return scheduledAt
        }
    val linkedSessionId: String?
        get() = when (targetKind) {
            "session" -> targetSessionId?.takeIf { it.isNotBlank() }
            "new" -> lastDeliveryTargetSessionId?.takeIf { it.isNotBlank() }
            else -> lastDeliveryTargetSessionId?.takeIf { it.isNotBlank() }
        }
}

private fun parseWeekdays(arr: JSONArray?): List<Int> {
    if (arr == null) return emptyList()
    val out = ArrayList<Int>(arr.length())
    for (i in 0 until arr.length()) {
        val day = arr.optInt(i, 0)
        if (day in 1..7 && day !in out) out += day
    }
    out.sort()
    return out
}

private fun parseNativeScheduleEntry(obj: JSONObject?): NativeScheduleEntry? {
    if (obj == null) return null
    val id = jobStr(obj, "id")
    if (id.isEmpty()) return null
    val target = obj.optJSONObject("target")
    val create = target?.optJSONObject("create")
    val lastDelivery = obj.optJSONObject("lastDelivery")
    val targetKind = jobStr(target, "kind").ifEmpty { "new_once" }
    return NativeScheduleEntry(
        id = id,
        kind = jobStr(obj, "kind"),
        title = jobStr(obj, "title").ifEmpty { id },
        prompt = jobStr(obj, "prompt"),
        status = jobStr(obj, "status").ifEmpty { "active" },
        scheduledAt = jobStr(obj, "scheduledAt"),
        updatedAt = jobStr(obj, "updatedAt").takeIf { it.isNotEmpty() },
        createdAt = jobStr(obj, "createdAt").takeIf { it.isNotEmpty() },
        time = jobStr(obj, "time").takeIf { it.isNotEmpty() },
        timeZone = jobStr(obj, "timeZone").takeIf { it.isNotEmpty() },
        everySeconds = jobLongOrNull(obj, "everySeconds"),
        afterSeconds = jobLongOrNull(obj, "afterSeconds"),
        weekdays = parseWeekdays(obj.optJSONArray("weekdays")),
        expression = jobStr(obj, "expression").takeIf { it.isNotEmpty() },
        rrule = jobStr(obj, "rrule").takeIf { it.isNotEmpty() },
        targetKind = targetKind,
        targetSessionId = jobStr(target, "sessionId").takeIf { it.isNotEmpty() },
        targetCwd = jobStr(create, "cwd").takeIf { it.isNotEmpty() },
        targetAgentPreset = jobStr(create, "agentPreset").takeIf { it.isNotEmpty() },
        executionActive = obj.optBoolean("executionActive"),
        deliveryFloorEndsAt = jobStr(obj, "deliveryFloorEndsAt").takeIf { it.isNotEmpty() },
        lastDeliveryTargetSessionId = jobStr(lastDelivery, "targetSessionId").takeIf { it.isNotEmpty() },
        lastDeliveryDeliveredAt = jobStr(lastDelivery, "deliveredAt").takeIf { it.isNotEmpty() },
        lastDeliveryMessageId = jobStr(lastDelivery, "messageId").takeIf { it.isNotEmpty() },
        lastDeliveryScheduledAt = jobStr(lastDelivery, "scheduledAt").takeIf { it.isNotEmpty() },
        lastDeliveryPrompt = jobStr(lastDelivery, "prompt").takeIf { it.isNotEmpty() },
    )
}

private fun parseIsoMillis(raw: String?): Long? {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty()) return null
    return runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { ZonedDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
}

private fun formatScheduleAbsolute(raw: String?, nowMillis: Long): String {
    val ms = parseIsoMillis(raw) ?: return raw.orEmpty()
    val zdt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val nowYear = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).year
    val datePart = if (zdt.year != nowYear) "${zdt.year}年${zdt.monthValue}月${zdt.dayOfMonth}日" else "${zdt.monthValue}月${zdt.dayOfMonth}日"
    return "$datePart ${pad2(zdt.hour)}:${pad2(zdt.minute)}"
}

private fun formatScheduleRelative(raw: String?, nowMillis: Long): String {
    val target = parseIsoMillis(raw) ?: return ""
    val diff = target - nowMillis
    if (diff == 0L) return "现在到期"
    val seconds = abs(diff) / 1000.0
    val unit: String
    val unitSeconds: Double
    when {
        seconds >= 86400.0 -> { unit = "天"; unitSeconds = 86400.0 }
        seconds >= 3600.0 -> { unit = "小时"; unitSeconds = 3600.0 }
        seconds >= 60.0 -> { unit = "分钟"; unitSeconds = 60.0 }
        else -> { unit = "秒"; unitSeconds = 1.0 }
    }
    return if (diff > 0) {
        val value = maxOf(1L, ceil(seconds / unitSeconds).toLong())
        "${value}${unit}后"
    } else {
        val value = maxOf(1L, floor(seconds / unitSeconds).toLong())
        "已逾期 ${value}$unit"
    }
}

private fun clockLabel(raw: String?): String {
    var s = (raw ?: "").trim()
    if (s.isEmpty()) return "09:00"
    val dot = s.indexOf('.')
    if (dot >= 0) s = s.substring(0, dot)
    if (s.length == 8 && s.endsWith(":00")) s = s.substring(0, 5)
    return if (s.length >= 5 && s[2] == ':') s else "09:00"
}

private fun parseEditableTime(raw: String?): LocalTime? {
    val parts = (raw ?: "").trim().split(':')
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return LocalTime.of(h, m)
}

private fun parseEditableDate(raw: String?): LocalDate? {
    val s = (raw ?: "").trim()
    if (s.length != 10) return null
    return runCatching { LocalDate.parse(s) }.getOrNull()
}

private fun hhmm(time: LocalTime): String = "${pad2(time.hour)}:${pad2(time.minute)}"

private fun hhmmss(time: LocalTime): String = "${pad2(time.hour)}:${pad2(time.minute)}:00"

private fun formatEditorDate(raw: String): String =
    parseEditableDate(raw)?.let { "${it.year}年${it.monthValue}月${it.dayOfMonth}日" } ?: raw

private fun zoneOffsetLabel(zoneId: String): String {
    val zone = runCatching { ZoneId.of(zoneId) }.getOrNull() ?: return "未知时区"
    val total = zone.rules.getOffset(Instant.now()).totalSeconds
    val sign = if (total < 0) "-" else "+"
    val absolute = abs(total)
    return "UTC$sign${pad2(absolute / 3600)}:${pad2((absolute % 3600) / 60)}"
}

private fun zoneDisplay(zoneId: String): String = "${zoneId}（${zoneOffsetLabel(zoneId)}）"

private val AUTO_COMMON_ZONES = listOf(
    "Asia/Shanghai", "Asia/Hong_Kong", "Asia/Taipei", "Asia/Tokyo", "Asia/Seoul",
    "Asia/Singapore", "Asia/Kolkata", "Asia/Dubai", "Europe/London", "Europe/Paris",
    "Europe/Berlin", "Europe/Moscow", "America/New_York", "America/Chicago",
    "America/Denver", "America/Los_Angeles", "America/Sao_Paulo", "Australia/Sydney",
    "Pacific/Auckland",
)

private fun autoZoneChoices(stored: String, system: String): List<String> {
    val out = ArrayList<String>()
    fun add(id: String) {
        val z = id.trim()
        if (z.isNotEmpty() && z !in out) out += z
    }
    add(system)
    val s = stored.trim()
    if (s.isNotEmpty() && s != system && runCatching { ZoneId.of(s) }.isFailure) add(s)
    add("UTC")
    AUTO_COMMON_ZONES.forEach(::add)
    add(s)
    return out
}

private fun zoneIsValid(zone: String): Boolean = runCatching { ZoneId.of(zone.trim()) }.isSuccess

private fun autoRepeatLabel(draft: AutoDraft): String = when (draft.repeat) {
    AutoRepeat.Once -> "仅一次"
    AutoRepeat.Minutely -> "每 N 分钟"
    AutoRepeat.Hourly -> "每 N 小时"
    AutoRepeat.Daily -> "每天"
    AutoRepeat.Weekly -> "每周"
    AutoRepeat.Monthly -> "每月"
    AutoRepeat.Custom -> "自定义"
}

private fun weekdaysLabel(days: List<Int>): String {
    if (days.isEmpty()) return ""
    val names = listOf("一", "二", "三", "四", "五", "六", "日")
    return days.sorted().mapNotNull { day -> names.getOrNull(day - 1) }.joinToString("、")
}

private fun everyText(seconds: Long): String {
    if (seconds <= 0L) return "每 1 分钟"
    return when {
        seconds % 86400L == 0L -> "每 ${seconds / 86400L} 天"
        seconds % 3600L == 0L -> "每 ${seconds / 3600L} 小时"
        seconds % 60L == 0L -> "每 ${seconds / 60L} 分钟"
        else -> "每 ${seconds} 秒"
    }
}

private fun withZoneSuffix(base: String, zone: String?, system: String): String {
    val z = zone?.trim().orEmpty()
    if (z.isEmpty() || z == system) return base
    return "${base}（${zoneDisplay(z)}）"
}

/** Cron 常用句式的中文预览；复杂表达式回退「自定义」。 */
private fun cronPreviewZh(expression: String?): String? {
    val fields = (expression ?: "").trim().split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
    if (fields.size != 5) return null
    val minute = fields[0]
    val hour = fields[1]
    val dom = fields[2]
    val month = fields[3]
    val dow = fields[4]
    if (month != "*") return null
    val dayText = when {
        dom == "*" && dow == "*" -> "每天"
        dom == "*" -> {
            val parts = dow.split(',')
            if (parts.isEmpty()) return null
            val mapped = ArrayList<String>()
            for (p in parts) {
                if (p.contains('-')) {
                    val ends = p.split('-')
                    if (ends.size != 2) return null
                    val from = cronDowName(ends[0].toIntOrNull() ?: return null) ?: return null
                    val to = cronDowName(ends[1].toIntOrNull() ?: return null) ?: return null
                    mapped += "${from}至${to}"
                } else {
                    mapped += cronDowName(p.toIntOrNull() ?: return null) ?: return null
                }
            }
            "每周${mapped.joinToString("、")}"
        }
        dow == "*" -> {
            val day = dom.toIntOrNull() ?: return null
            if (day !in 1..31) return null
            "每月 $day 日"
        }
        else -> return null
    }
    val timeText = when {
        minute == "*" && hour == "*" -> "每分钟"
        minute.startsWith("*/") && hour == "*" -> {
            val step = minute.removePrefix("*/").toIntOrNull() ?: return null
            if (step < 1) return null
            "每 $step 分钟"
        }
        hour == "*" -> {
            val m = minute.toIntOrNull() ?: return null
            if (m !in 0..59) return null
            if (m == 0) "每小时" else "每小时的第 $m 分钟"
        }
        hour.startsWith("*/") -> {
            val step = hour.removePrefix("*/").toIntOrNull() ?: return null
            val m = minute.toIntOrNull() ?: return null
            if (step < 1 || m != 0) return null
            "每 $step 小时"
        }
        else -> {
            val h = hour.toIntOrNull() ?: return null
            val m = minute.toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            "${pad2(h)}:${pad2(m)}"
        }
    }
    return if (dayText == "每天" && timeText.startsWith("每")) timeText else "$dayText $timeText"
}

private fun cronDowName(value: Int): String? = when (value) {
    0, 7 -> "周日"
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    else -> null
}

private data class RruleStart(val timeZone: String?, val date: String?, val time: String?)

private fun parseRruleStart(rrule: String?): RruleStart? {
    val line = (rrule ?: "").lines().map { it.trim() }.firstOrNull { it.startsWith("DTSTART") } ?: return null
    val colon = line.indexOf(':')
    if (colon < 0) return null
    val head = line.substring(0, colon)
    val body = line.substring(colon + 1)
    val zone = if (head.startsWith("DTSTART;TZID=")) head.removePrefix("DTSTART;TZID=") else null
    val basic = body.removeSuffix("Z")
    if (basic.length < 15 || basic[8] != 'T') return null
    val year = basic.substring(0, 4).toIntOrNull() ?: return null
    val month = basic.substring(4, 6).toIntOrNull() ?: return null
    val day = basic.substring(6, 8).toIntOrNull() ?: return null
    val hour = basic.substring(9, 11).toIntOrNull() ?: return null
    val minute = basic.substring(11, 13).toIntOrNull() ?: return null
    val second = basic.substring(13, 15).toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
    return RruleStart(zone, "${year}-${pad2(month)}-${pad2(day)}", "${pad2(hour)}:${pad2(minute)}:${pad2(second)}")
}

private fun parseRruleFields(rrule: String?): Map<String, String> {
    val line = (rrule ?: "").lines().map { it.trim() }.firstOrNull { it.startsWith("RRULE:") } ?: return emptyMap()
    val body = line.removePrefix("RRULE:")
    val out = LinkedHashMap<String, String>()
    for (part in body.split(';')) {
        val eq = part.indexOf('=')
        if (eq > 0) out[part.substring(0, eq)] = part.substring(eq + 1)
    }
    return out
}

private fun isoWeekdayOf(date: LocalDate): Int = date.dayOfWeek.value

private fun parseByDay(value: String?): List<Int> {
    if (value.isNullOrBlank()) return emptyList()
    val order = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    val out = ArrayList<Int>()
    for (part in value.split(',')) {
        val idx = order.indexOf(part.trim())
        if (idx >= 0) out += idx + 1
    }
    return out.sorted()
}

/** Host 记录的频率摘要（列表/详情共用）。 */
private fun scheduleFrequencyText(entry: NativeScheduleEntry): String {
    val system = ZoneId.systemDefault().id
    return when (entry.kind) {
        "after", "at" -> "仅一次"
        "every" -> everyText(entry.everySeconds ?: 0L)
        "daily" -> withZoneSuffix("每天 ${clockLabel(entry.time)}", entry.timeZone, system)
        "weekly" -> withZoneSuffix("每周${weekdaysLabel(entry.weekdays)} ${clockLabel(entry.time)}", entry.timeZone, system)
        "cron" -> {
            val zone = entry.timeZone
            val preview = cronPreviewZh(entry.expression)
            val base = preview ?: "自定义"
            withZoneSuffix(base, zone, system)
        }
        "rrule" -> rruleFrequencyText(entry, system)
        else -> "自定义"
    }
}

private fun rruleFrequencyText(entry: NativeScheduleEntry, system: String): String {
    val rrule = entry.rrule.orEmpty()
    val start = parseRruleStart(rrule) ?: return "自定义"
    val fields = parseRruleFields(rrule)
    val freq = fields["FREQ"] ?: return "自定义"
    val interval = fields["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val zone = start.timeZone ?: "UTC"
    val startTime = start.time ?: "09:00:00"
    val byHour = fields["BYHOUR"]?.toIntOrNull()
    val byMinute = fields["BYMINUTE"]?.toIntOrNull()
    val time = if (byHour != null && byMinute != null) "${pad2(byHour)}:${pad2(byMinute)}" else clockLabel(startTime).take(5)
    val hasTimer = fields.containsKey("COUNT") || fields.containsKey("UNTIL") || fields.containsKey("BYSECOND")
    if (freq == "DAILY" && fields["COUNT"] == "1" && fields.size == 2) return "仅一次"
    if (hasTimer) return "自定义"
    return when (freq) {
        "MINUTELY" -> if (fields.keys.all { it == "FREQ" || it == "INTERVAL" }) "每 $interval 分钟" else "自定义"
        "HOURLY" -> if (fields.keys.all { it == "FREQ" || it == "INTERVAL" }) "每 $interval 小时" else "自定义"
        "DAILY" -> {
            val allowed = fields.keys.all { it == "FREQ" || it == "INTERVAL" || it == "BYHOUR" || it == "BYMINUTE" || it == "BYSETPOS" }
            if (!allowed) return "自定义"
            val base = if (interval == 1) "每天 $time" else "每 $interval 天 $time"
            withZoneSuffix(base, zone, system)
        }
        "WEEKLY" -> {
            val allowed = fields.keys.all { it == "FREQ" || it == "INTERVAL" || it == "BYDAY" }
            if (!allowed) return "自定义"
            val days = parseByDay(fields["BYDAY"]).ifEmpty { listOf(isoWeekdayOf(parseEditableDate(start.date.orEmpty()) ?: LocalDate.now())) }
            val dayText = weekdaysLabel(days)
            val base = if (interval == 1) "每周$dayText $time" else "每 $interval 周的周$dayText $time"
            withZoneSuffix(base, zone, system)
        }
        "MONTHLY" -> {
            val allowed = fields.keys.all { it == "FREQ" || it == "INTERVAL" || it == "BYMONTHDAY" || it == "BYSETPOS" }
            if (!allowed || fields["BYSETPOS"] != "1") return "自定义"
            val day = fields["BYMONTHDAY"]?.split(',')?.firstOrNull()?.toIntOrNull() ?: return "自定义"
            val base = if (interval == 1) "每月 ${day} 日 ${time}，不足该日则月末" else "每 ${interval} 个月的 ${day} 日 ${time}，不足该日则月末"
            withZoneSuffix(base, zone, system)
        }
        else -> "自定义"
    }
}

/** 列表行的摘要：状态 + 频率 + 下次计划时间（仅 active）。 */
private fun scheduleRowSummary(entry: NativeScheduleEntry, nowMillis: Long): String {
    val parts = ArrayList<String>()
    if (entry.status != "active") parts += if (entry.status == "paused") "已暂停" else if (entry.status == "ended") "已结束" else entry.status
    parts += scheduleFrequencyText(entry)
    if (entry.status == "active") {
        val next = entry.nextRunAt
        if (next.isNotBlank()) {
            parts += "下次计划时间：${formatScheduleAbsolute(next, nowMillis)} (${formatScheduleRelative(next, nowMillis)})"
        }
    }
    return parts.joinToString(" · ")
}

// ── Schedule 编辑草稿 ─────────────────────────────────────────────────────

private enum class AutoRepeat { Once, Minutely, Hourly, Daily, Weekly, Monthly, Custom }

private data class AutoDraft(
    val title: String = "",
    val prompt: String = "",
    val repeat: AutoRepeat = AutoRepeat.Daily,
    val interval: String = "1",
    val date: String = "",
    val time: String = "09:00",
    val weekdays: Set<Int> = emptySet(),
    val monthDay: Int = 1,
    val timeZone: String = "",
    val customText: String = "",
    val targetKind: String = "new_once",
    val targetSessionId: String = "",
    val targetCwd: String = "",
    val targetAgentPreset: String = "",
)

private fun newAutoDraft(): AutoDraft {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    return AutoDraft(
        date = today.toString(),
        weekdays = setOf(isoWeekdayOf(today)),
        monthDay = today.dayOfMonth,
        timeZone = zone.id,
        targetKind = "new_once",
    )
}

private fun instantToEditorZone(atMillis: Long, system: ZoneId): Pair<String, LocalDateTime> {
    val instant = Instant.ofEpochMilli(atMillis)
    val local = instant.atZone(system).toLocalDateTime()
    val roundTrip = local.atZone(system).toInstant().toEpochMilli()
    return if (abs(roundTrip - atMillis) <= 999L) system.id to local else "UTC" to instant.atZone(ZoneOffset.UTC).toLocalDateTime()
}

private fun draftFromRrule(entry: NativeScheduleEntry, base: AutoDraft): AutoDraft {
    val rrule = entry.rrule.orEmpty()
    val start = parseRruleStart(rrule)
    val fields = parseRruleFields(rrule)
    val freq = fields["FREQ"]
    val zone = start?.timeZone ?: "UTC"
    val startDate = start?.date
    val startTime = start?.time ?: "09:00:00"
    val interval = fields["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val byHour = fields["BYHOUR"]?.toIntOrNull()
    val byMinute = fields["BYMINUTE"]?.toIntOrNull()
    val time = if (byHour != null && byMinute != null) "${pad2(byHour)}:${pad2(byMinute)}" else clockLabel(startTime).take(5)
    val common = base.copy(timeZone = zone, time = time, date = startDate ?: base.date)
    if (freq == null || start == null) return base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
    val hasTimer = fields.containsKey("COUNT") || fields.containsKey("UNTIL") || fields.containsKey("BYSECOND")
    if (freq == "DAILY" && fields["COUNT"] == "1" && fields.size == 2) {
        return common.copy(repeat = AutoRepeat.Once, timeZone = zone, date = startDate ?: base.date)
    }
    if (hasTimer) return base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
    return when (freq) {
        "MINUTELY" -> if (fields.keys.all { it == "FREQ" || it == "INTERVAL" }) common.copy(repeat = AutoRepeat.Minutely, interval = interval.toString()) else base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
        "HOURLY" -> if (fields.keys.all { it == "FREQ" || it == "INTERVAL" }) common.copy(repeat = AutoRepeat.Hourly, interval = interval.toString()) else base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
        "DAILY" -> {
            val allowed = fields.keys.all { it == "FREQ" || it == "INTERVAL" || it == "BYHOUR" || it == "BYMINUTE" || it == "BYSETPOS" }
            if (allowed) common.copy(repeat = AutoRepeat.Daily) else base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
        }
        "WEEKLY" -> {
            val allowed = fields.keys.all { it == "FREQ" || it == "INTERVAL" || it == "BYDAY" }
            if (!allowed) return base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
            val parsed = parseEditableDate(startDate.orEmpty())
            val days = parseByDay(fields["BYDAY"]).ifEmpty { if (parsed != null) listOf(isoWeekdayOf(parsed)) else listOf(1) }
            common.copy(repeat = AutoRepeat.Weekly, weekdays = days.toSet())
        }
        "MONTHLY" -> {
            val allowed = fields.keys.all { it == "FREQ" || it == "INTERVAL" || it == "BYMONTHDAY" || it == "BYSETPOS" }
            if (!allowed || fields["BYSETPOS"] != "1") return base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
            val day = fields["BYMONTHDAY"]?.split(',')?.firstOrNull()?.toIntOrNull() ?: return base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
            common.copy(repeat = AutoRepeat.Monthly, monthDay = day.coerceIn(1, 31))
        }
        else -> base.copy(repeat = AutoRepeat.Custom, customText = rrule, timeZone = zone)
    }
}

private fun draftFromEntry(entry: NativeScheduleEntry): AutoDraft {
    val system = ZoneId.systemDefault()
    val targetKind = entry.targetKind.ifBlank { "new_once" }
    val targetSession = if (targetKind == "session") entry.targetSessionId.orEmpty() else ""
    val base = newAutoDraft().copy(
        title = entry.title,
        prompt = entry.prompt,
        timeZone = system.id,
        targetKind = targetKind,
        targetSessionId = targetSession,
        targetCwd = if (targetKind != "session") entry.targetCwd.orEmpty() else "",
        targetAgentPreset = if (targetKind != "session") entry.targetAgentPreset.orEmpty() else "",
    )
    return when (entry.kind) {
        "after", "at" -> {
            val at = parseIsoMillis(entry.scheduledAt)
            if (at == null) {
                base.copy(repeat = AutoRepeat.Custom, customText = "", timeZone = system.id)
            } else {
                val (zone, local) = instantToEditorZone(at, system)
                base.copy(
                    repeat = AutoRepeat.Once,
                    date = local.toLocalDate().toString(),
                    time = hhmm(local.toLocalTime()),
                    timeZone = zone,
                )
            }
        }
        "every" -> {
            val seconds = entry.everySeconds ?: 60L
            val hourly = seconds % 3600L == 0L
            val at = parseIsoMillis(entry.scheduledAt)
            val local = at?.let { Instant.ofEpochMilli(it).atZone(system).toLocalDateTime() }
            base.copy(
                repeat = if (hourly) AutoRepeat.Hourly else AutoRepeat.Minutely,
                interval = maxOf(1L, seconds / (if (hourly) 3600L else 60L)).toString(),
                date = local?.toLocalDate()?.toString() ?: base.date,
                time = local?.let { hhmm(it.toLocalTime()) } ?: base.time,
                timeZone = system.id,
            )
        }
        "daily" -> base.copy(repeat = AutoRepeat.Daily, time = clockLabel(entry.time).take(5), timeZone = entry.timeZone ?: system.id)
        "weekly" -> base.copy(
            repeat = AutoRepeat.Weekly,
            time = clockLabel(entry.time).take(5),
            weekdays = entry.weekdays.filter { it in 1..7 }.toSet().ifEmpty { setOf(1) },
            timeZone = entry.timeZone ?: system.id,
        )
        "cron" -> base.copy(repeat = AutoRepeat.Custom, customText = entry.expression.orEmpty(), timeZone = entry.timeZone ?: system.id)
        "rrule" -> draftFromRrule(entry, base)
        else -> base.copy(repeat = AutoRepeat.Custom, customText = entry.expression ?: entry.rrule.orEmpty(), timeZone = entry.timeZone ?: system.id)
    }
}

private fun draftTimingKey(draft: AutoDraft): String = when (draft.repeat) {
    AutoRepeat.Once -> "once|${draft.date}|${draft.time}|${draft.timeZone}"
    AutoRepeat.Minutely -> "every|${draft.interval}|minute"
    AutoRepeat.Hourly -> "every|${draft.interval}|hour"
    AutoRepeat.Daily -> "daily|${draft.time}|${draft.timeZone}"
    AutoRepeat.Weekly -> "weekly|${draft.time}|${draft.timeZone}|${draft.weekdays.sorted().joinToString(",")}"
    AutoRepeat.Monthly -> "monthly|${draft.monthDay}|${draft.time}|${draft.timeZone}"
    AutoRepeat.Custom -> "custom|${draft.customText.trim()}|${draft.timeZone}"
}

private fun draftTargetKey(draft: AutoDraft): String =
    scheduleTargetFingerprint(draft.targetKind, draft.targetSessionId, draft.targetCwd, draft.targetAgentPreset)

internal fun scheduleTargetFingerprint(kind: String, sessionId: String, cwd: String, agentPreset: String): String =
    if (kind == "session") "session|$sessionId" else "${kind.ifBlank { "new_once" }}|${cwd.trim()}|${agentPreset.trim()}"

internal fun scheduleTargetPayload(kind: String, sessionId: String, cwd: String, agentPreset: String): JSONObject {
    val normalizedKind = kind.ifBlank { "new_once" }
    val target = JSONObject().put("kind", normalizedKind)
    if (normalizedKind == "session") {
        target.put("sessionId", sessionId)
    } else {
        val create = JSONObject()
        cwd.trim().takeIf { it.isNotEmpty() }?.let { create.put("cwd", it) }
        agentPreset.trim().takeIf { it.isNotEmpty() }?.let { create.put("agentPreset", it) }
        target.put("create", create)
    }
    return target
}

private fun draftCoreKey(draft: AutoDraft): String =
    "${draft.title.trim()}\u0001${draft.prompt.trim()}\u0001${draftTargetKey(draft)}"

private fun draftDirty(draft: AutoDraft, original: AutoDraft): Boolean =
    draftCoreKey(draft) != draftCoreKey(original) || draftTimingKey(draft) != draftTimingKey(original)

private sealed interface TimingBuild {
    data class Ok(val timing: JSONObject) : TimingBuild
    data class Err(val message: String) : TimingBuild
}

private fun monthlyRRule(monthDay: Int, time: LocalTime, zoneId: String, nowMillis: Long): String? {
    val zone = runCatching { ZoneId.of(zoneId) }.getOrNull() ?: return null
    var ym = YearMonth.from(Instant.ofEpochMilli(nowMillis).atZone(zone))
    var candidate: LocalDateTime? = null
    for (i in 0..24) {
        val day = minOf(monthDay, ym.lengthOfMonth())
        val local = LocalDateTime.of(ym.year, ym.monthValue, day, time.hour, time.minute, 0)
        if (local.atZone(zone).toInstant().toEpochMilli() > nowMillis) {
            candidate = local
            break
        }
        ym = ym.plusMonths(1)
    }
    val local = candidate ?: return null
    val stamp = "${pad2(local.year % 10000)}${pad2(local.monthValue)}${pad2(local.dayOfMonth)}T${pad2(local.hour)}${pad2(local.minute)}00"
    return "DTSTART;TZID=$zoneId:$stamp\nRRULE:FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=$monthDay,-1;BYSETPOS=1"
}

/** 自定义 RRULE 模板（每天 at draft.time）。 */
private fun dailyRRuleTemplate(draft: AutoDraft, nowMillis: Long): String? {
    val zone = runCatching { ZoneId.of(draft.timeZone) }.getOrNull() ?: return null
    val time = parseEditableTime(draft.time) ?: return null
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    var local = LocalDateTime.of(now.toLocalDate(), time)
    if (local.atZone(zone).toInstant().toEpochMilli() <= nowMillis) local = local.plusDays(1)
    val stamp = "${pad2(local.year % 10000)}${pad2(local.monthValue)}${pad2(local.dayOfMonth)}T${pad2(local.hour)}${pad2(local.minute)}00"
    return "DTSTART;TZID=${draft.timeZone}:$stamp\nRRULE:FREQ=DAILY;INTERVAL=1"
}

private fun buildTiming(draft: AutoDraft, nowMillis: Long): TimingBuild {
    val zoneId = draft.timeZone.trim()
    return when (draft.repeat) {
        AutoRepeat.Once -> {
            val date = parseEditableDate(draft.date) ?: return TimingBuild.Err("请选择有效的日期")
            val time = parseEditableTime(draft.time) ?: return TimingBuild.Err("请选择有效的时间")
            if (!zoneIsValid(zoneId)) return TimingBuild.Err("请选择有效的时区")
            val zone = ZoneId.of(zoneId)
            val local = LocalDateTime.of(date, time)
            if (local.atZone(zone).toInstant().toEpochMilli() <= nowMillis) {
                return TimingBuild.Err("请选择未来的运行时间；恢复前请先修改任务时间")
            }
            val at = JSONObject()
                .put("date", date.toString())
                .put("time", hhmmss(time))
                .put("time_zone", zoneId)
            TimingBuild.Ok(JSONObject().put("kind", "at").put("at", at))
        }
        AutoRepeat.Minutely, AutoRepeat.Hourly -> {
            val n = draft.interval.trim().toLongOrNull()
            if (n == null || n < 1L) return TimingBuild.Err("重复间隔需为不小于1的整数")
            val seconds = if (draft.repeat == AutoRepeat.Minutely) n * 60L else n * 3600L
            if (seconds < 60L) return TimingBuild.Err("重复间隔需为不小于1的整数")
            TimingBuild.Ok(JSONObject().put("kind", "every").put("every_seconds", seconds))
        }
        AutoRepeat.Daily -> {
            val time = parseEditableTime(draft.time) ?: return TimingBuild.Err("请选择有效的时间")
            if (!zoneIsValid(zoneId)) return TimingBuild.Err("请选择有效的时区")
            val daily = JSONObject().put("time", hhmmss(time)).put("time_zone", zoneId)
            TimingBuild.Ok(JSONObject().put("kind", "daily").put("daily", daily))
        }
        AutoRepeat.Weekly -> {
            val time = parseEditableTime(draft.time) ?: return TimingBuild.Err("请选择有效的时间")
            if (!zoneIsValid(zoneId)) return TimingBuild.Err("请选择有效的时区")
            if (draft.weekdays.isEmpty()) return TimingBuild.Err("请至少选择一天")
            val days = JSONArray()
            draft.weekdays.sorted().forEach { if (it in 1..7) days.put(it) }
            val weekly = JSONObject().put("time", hhmmss(time)).put("time_zone", zoneId).put("weekdays", days)
            TimingBuild.Ok(JSONObject().put("kind", "weekly").put("weekly", weekly))
        }
        AutoRepeat.Monthly -> {
            val time = parseEditableTime(draft.time) ?: return TimingBuild.Err("请选择有效的时间")
            if (!zoneIsValid(zoneId)) return TimingBuild.Err("请选择有效的时区")
            if (draft.monthDay !in 1..31) return TimingBuild.Err("每月日期需为1至31之间的整数")
            val rrule = monthlyRRule(draft.monthDay, time, zoneId, nowMillis) ?: return TimingBuild.Err("请选择有效的时区和时间")
            TimingBuild.Ok(JSONObject().put("kind", "rrule").put("rrule", rrule))
        }
        AutoRepeat.Custom -> {
            val text = draft.customText.trim()
            if (text.isEmpty()) return TimingBuild.Err("请输入 Cron 表达式或 DTSTART/RRULE 两行规则")
            if (text.startsWith("DTSTART")) {
                val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val dt = lines.firstOrNull { it.startsWith("DTSTART") }
                val rr = lines.firstOrNull { it.startsWith("RRULE:") }
                if (dt == null || rr == null) return TimingBuild.Err("自定义 RRULE 需包含 DTSTART 与 RRULE 两行")
                TimingBuild.Ok(JSONObject().put("kind", "rrule").put("rrule", "$dt\n$rr"))
            } else {
                val fields = text.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
                if (fields.size != 5) return TimingBuild.Err("Cron 表达式需为 5 个字段：分 时 日 月 周")
                if (!zoneIsValid(zoneId)) return TimingBuild.Err("请选择有效的时区")
                val cron = JSONObject().put("expression", text).put("time_zone", zoneId)
                TimingBuild.Ok(JSONObject().put("kind", "cron").put("cron", cron))
            }
        }
    }
}

private fun buildTargetPayload(draft: AutoDraft): JSONObject =
    scheduleTargetPayload(draft.targetKind, draft.targetSessionId, draft.targetCwd, draft.targetAgentPreset)

private fun validateDraftBasics(draft: AutoDraft): String? {
    if (draft.title.trim().isEmpty() || draft.prompt.trim().isEmpty()) return "请填写任务名称和内容"
    if (draft.title.trim().length > 120) return "任务名称需为1至120个字符"
    if (draft.targetKind == "session" && draft.targetSessionId.isBlank()) return "请选择关联会话"
    return null
}

private sealed interface AutoCall {
    data class Ok(val value: Any?) : AutoCall
    data class Err(val code: String, val message: String, val details: JSONObject?) : AutoCall
}

private fun scheduleRpc(activity: NativeClientActivity, method: String, args: JSONObject): AutoCall {
    val raw = try {
        when (method) {
            // schedule 系列与 job/kill 优先走 typed 包装；其余方法保留 raw 逃生舱。
            "schedule/catalog" -> activity.scheduleCatalog()
            "schedule/create" -> activity.scheduleCreate(args.optJSONObject("request")?.toString() ?: "{}")
            "schedule/edit" -> activity.scheduleEdit(args.optJSONObject("request")?.toString() ?: "{}")
            "schedule/run" -> activity.scheduleRun(args.optJSONObject("request")?.toString() ?: "{}")
            "schedule/history" -> {
                val request = args.optJSONObject("request")
                val before = request?.optString("before").orEmpty().trim()
                if (before.isNotEmpty()) {
                    // 游标分页（before）尚无 typed 包装，走 raw envelope 同协议路径。
                    activity.rpcEnvelopeRaw("schedule/history", args.toString())
                } else {
                    val id = request?.optString("id").orEmpty()
                    val limit = request?.optInt("limit", 20) ?: 20
                    activity.scheduleHistory(id, limit)
                }
            }
            "job/kill" -> {
                val request = args.optJSONObject("request")
                val sessionId = request?.optString("sessionId").orEmpty()
                val jobId = request?.optString("jobId").orEmpty()
                activity.jobKill(sessionId, jobId)
            }
            else -> activity.rpcEnvelopeRaw(method, args.toString())
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        return AutoCall.Err("", t.message ?: t.javaClass.simpleName, null)
    }
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return AutoCall.Err("", "响应格式异常", null)
    if (root.optBoolean("ok")) return AutoCall.Ok(root.opt("value"))
    val err = root.optJSONObject("error")
    val message = err?.optString("message").orEmpty().trim()
    return AutoCall.Err(err?.optString("code").orEmpty(), message.ifEmpty { "请求失败" }, err?.optJSONObject("details"))
}

private fun scheduleFailureMessage(call: AutoCall.Err): String {
    return when (call.code) {
        "schedule/input-invalid" -> {
            when (call.details?.optString("code").orEmpty()) {
                "not_future" -> "请选择未来的运行时间；恢复前请先修改任务时间"
                "invalid_time_zone" -> "请选择有效的时区"
                "frequency_too_high" -> "此规则的运行频率过高或过于复杂，请选择其他重复方式"
                "time_out_of_range" -> "所选时间超出支持范围，请选择更近的未来时间"
                "invalid_prompt" -> "任务名称需为1至120个字符，且内容不能为空"
                "invalid_selector", "invalid_rule" -> "请检查规则内容和时区"
                "subagent_session" -> "该会话不支持自动化任务"
                else -> call.message.ifBlank { "请检查任务内容后重试" }
            }
        }
        "schedule/target-archived" -> "关联会话已归档，无法执行此任务。请更换执行位置，或取消归档后再试。"
        "schedule_not_found" -> "任务已不可用，可能已被删除"
        "schedule_conflict" -> "任务已在其他位置更新。可保留修改并复核最新值，或放弃更改。"
        "schedule_execution_pending" -> "此任务已排队、执行中或刚执行过，请稍后再试"
        else -> call.message.ifBlank { if (call.code.isNotBlank()) "操作失败（${call.code}）" else "操作失败，请重试" }
    }
}

private fun valueCode(value: Any?): String? {
    val obj = value as? JSONObject ?: return null
    val code = obj.optString("code").trim()
    return code.takeIf { it.isNotEmpty() }
}

private fun loadScheduleCatalog(activity: NativeClientActivity): List<NativeScheduleEntry> {
    val call = scheduleRpc(activity, "schedule/catalog", JSONObject())
    return when (call) {
        is AutoCall.Err -> throw IllegalStateException(scheduleFailureMessage(call))
        is AutoCall.Ok -> {
            val arr = call.value as? JSONArray ?: JSONArray()
            val out = ArrayList<NativeScheduleEntry>(arr.length())
            for (i in 0 until arr.length()) {
                parseNativeScheduleEntry(arr.optJSONObject(i))?.let { out += it }
            }
            out
        }
    }
}

// ── 共用小控件（触控热区 >= 44dp）──────────────────────────────────────────

@Composable
private fun AutoIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalDshPalette.current.textSecondary,
    background: Color = Color.Transparent,
) {
    Box(
        modifier = modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(background), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = tint.copy(alpha = if (enabled) 1f else 0.35f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AutoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 8,
    enabled: Boolean = true,
    minHeight: Dp = 44.dp,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Default,
    centerText: Boolean = false,
    textStyle: TextStyle? = null,
) {
    val p = LocalDshPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    val style = textStyle ?: TextStyle(color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        textStyle = style.copy(textAlign = if (centerText) TextAlign.Center else TextAlign.Start),
        cursorBrush = SolidColor(p.accent),
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        interactionSource = interaction,
        decorationBox = { inner ->
            Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = minHeight).clip(shape)
                    .background(if (enabled) p.inputMajor else p.selector)
                    .border(1.dp, if (focused) p.accent else p.borderL3, shape)
                    .padding(horizontal = 12.dp, vertical = if (singleLine) 0.dp else 10.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = p.textTertiary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        maxLines = if (singleLine) 1 else 4,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (centerText) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                inner()
            }
        },
    )
}

@Composable
private fun AutoFieldLabel(text: String) {
    Text(text, color = LocalDshPalette.current.textPrimary, fontSize = 14.sp, lineHeight = 20.sp)
}

@Composable
private fun AutoLabeledField(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier = modifier) {
        AutoFieldLabel(label)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun AutoSelectorRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    chevronRes: Int = R.drawable.lucide_ic_chevron_down,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, maxLines = 1)
        Spacer(Modifier.width(12.dp))
        Row(
            modifier = Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = value,
                color = if (enabled) p.textPrimary else p.textTertiary,
                fontSize = 14.sp,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            Icon(painterResource(chevronRes), null, tint = p.textTertiary, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun AutoRuleDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(LocalDshPalette.current.borderL3))
}

@Composable
private fun AutoFilterTab(text: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Box(
        modifier = Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.height(32.dp).clip(RoundedCornerShape(12.dp))
                .background(if (selected) p.selector else Color.Transparent)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = if (selected) p.textPrimary else p.textTertiary, fontSize = 14.sp, lineHeight = 22.sp, maxLines = 1)
        }
    }
}

@Composable
private fun AutoSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier.fillMaxWidth().height(44.dp).clip(shape)
            .background(p.inputMajor).border(1.dp, if (focused) p.accent else p.borderL3, shape)
            .padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.lucide_ic_search), null, tint = p.textTertiary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = TextStyle(color = p.textPrimary, fontSize = 16.sp, lineHeight = 22.sp),
            cursorBrush = SolidColor(p.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
            interactionSource = interaction,
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(placeholder, color = p.textTertiary, fontSize = 16.sp, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(
                modifier = Modifier.size(44.dp).clickable { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_x), "清空搜索", tint = p.textTertiary, modifier = Modifier.size(15.dp))
            }
        } else {
            Spacer(Modifier.width(10.dp))
        }
    }
}

@Composable
private fun AutoRecommendDialog(
    onPick: (ScheduleRecommendation) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalDshPalette.current
    AutoDialog(title = "推荐任务", onDismiss = onDismiss) {
        Text(
            "选择后会在新会话中发送对应需求，由智能体按模板创建任务；可再按需微调。",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            items(SCHEDULE_RECOMMENDATIONS, key = { it.title }) { recommendation ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(12.dp))
                        .clickable { onPick(recommendation) }.padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.size(18.dp).padding(top = 2.dp), contentAlignment = Alignment.TopStart) {
                        Icon(
                            painterResource(R.drawable.lucide_ic_sparkle),
                            contentDescription = null,
                            tint = p.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                recommendation.title,
                                color = p.textPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(recommendation.schedule, color = p.textTertiary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            recommendation.description,
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalDshPalette.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogAlpha = rememberDialogEntranceAlpha()
        Box(
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = dialogAlpha() }.background(p.scrim)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().widthIn(max = 390.dp).clip(RoundedCornerShape(28.dp))
                    .background(p.layer2).border(1.dp, p.borderL2, RoundedCornerShape(28.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    AutoIconButton(R.drawable.lucide_ic_x, "关闭", onDismiss)
                }
                Column(modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp), content = content)
            }
        }
    }
}

// ── Jobs 会话面板 ─────────────────────────────────────────────────────────

@Composable
internal fun NativeJobsPanel(activity: NativeClientActivity, sessionId: String, onClose: () -> Unit) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var jobs by remember(sessionId) { mutableStateOf<List<NativeJobView>>(emptyList()) }
    var jobQuery by remember(sessionId) { mutableStateOf("") }
    var loaded by remember(sessionId) { mutableStateOf(false) }
    var listError by remember(sessionId) { mutableStateOf<String?>(null) }
    var reloadKey by remember(sessionId) { mutableIntStateOf(0) }
    var expandedId by remember(sessionId) { mutableStateOf<String?>(null) }
    var armedId by remember(sessionId) { mutableStateOf<String?>(null) }
    var killingId by remember(sessionId) { mutableStateOf<String?>(null) }
    var killErrorId by remember(sessionId) { mutableStateOf<String?>(null) }
    var killErrorAt by remember(sessionId) { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    BackHandler { onClose() }

    LaunchedEffect(Unit) {
        while (isActive) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    LaunchedEffect(sessionId, activity.clientGeneration, reloadKey) {
        var attempt = 0
        while (isActive) {
            var stream: DshStream? = null
            try {
                val s = withContext(Dispatchers.IO) { activity.openJobList(sessionId) }
                stream = s
                listError = null
                while (isActive) {
                    val event = withContext(Dispatchers.IO) { s.next(500) }
                    if (event is DshStreamEvent.Timeout) continue
                    when (event) {
                        is DshStreamEvent.Item -> {
                            val frame = runCatching { JSONObject(event.valueJson) }.getOrNull() ?: continue
                            if (frame.optString("type") == "rows") {
                                jobs = parseJobRows(frame)
                                loaded = true
                                attempt = 0
                            }
                        }
                        is DshStreamEvent.Error -> {
                            listError = "后台任务流错误：${event.code}: ${event.message}"
                            loaded = true
                            break
                        }
                        DshStreamEvent.End, DshStreamEvent.Closed -> break
                        DshStreamEvent.Timeout -> Unit
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                listError = if (loaded) "后台任务流已断开：${t.message ?: t.javaClass.simpleName}" else "无法加载后台任务：${t.message ?: t.javaClass.simpleName}"
                loaded = true
            } finally {
                runCatching { stream?.shutdown() }
            }
            if (!isActive) break
            attempt++
            if (attempt > 12) {
                if (listError == null) listError = "无法连接后台任务流"
                break
            }
            delay(minOf(800L shl minOf(attempt - 1, 3), 8000L))
        }
    }

    LaunchedEffect(armedId) {
        val id = armedId ?: return@LaunchedEffect
        delay(4000)
        if (armedId == id) armedId = null
    }

    LaunchedEffect(killErrorAt) {
        val stamp = killErrorAt
        if (stamp == 0L) return@LaunchedEffect
        delay(4000)
        if (killErrorAt == stamp) killErrorId = null
    }

    LaunchedEffect(jobs) {
        val expanded = expandedId
        if (expanded != null && jobs.none { it.id == expanded }) expandedId = null
        val armed = armedId
        if (armed != null && jobs.none { it.id == armed && it.status == "running" }) armedId = null
    }

    fun handleStop(job: NativeJobView) {
        if (killingId != null) return
        if (armedId == job.id) {
            armedId = null
            killingId = job.id
            killErrorId = null
            scope.launch {
                try {
                    val args = JSONObject().put("request", JSONObject().put("sessionId", sessionId).put("jobId", job.id))
                    val call = withContext(Dispatchers.IO) { scheduleRpc(activity, "job/kill", args) }
                    when (call) {
                        is AutoCall.Err -> {
                            killErrorId = job.id
                            killErrorAt = System.currentTimeMillis()
                        }
                        is AutoCall.Ok -> {
                            val outcome = (call.value as? JSONObject)?.optString("outcome").orEmpty()
                            if (outcome == "already-finished") {
                                listError = null
                                reloadKey++
                            } else {
                                jobs = jobs.map {
                                    if (it.id == job.id && it.status == "running") it.copy(status = "stopping") else it
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    killErrorId = job.id
                    killErrorAt = System.currentTimeMillis()
                } finally {
                    if (killingId == job.id) killingId = null
                }
            }
        } else {
            killErrorId = null
            armedId = job.id
        }
    }

    Column(Modifier.fillMaxSize().background(p.bgBase)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AutoIconButton(R.drawable.lucide_ic_x, "关闭", onClose)
            Spacer(Modifier.weight(1f))
            Text("后台任务", color = p.textPrimary, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            AutoIconButton(R.drawable.lucide_ic_refresh_cw, "刷新后台任务", {
                listError = null
                if (jobs.isEmpty()) loaded = false
                reloadKey++
            })
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))

        val activeQuery = if (jobs.size >= 4) jobQuery else ""
        if (jobs.size >= 4) {
            MobTextField(
                value = jobQuery,
                onValueChange = { jobQuery = it },
                placeholder = "搜索后台任务标签、状态或详情",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                singleLine = true,
                textSize = 13,
            )
        }
        val shownJobs = filterJobViews(jobs, activeQuery)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                !loaded && listError == null -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("正在加载后台任务…", color = p.textTertiary, fontSize = 13.sp)
                    }
                }
                listError != null && jobs.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("无法加载后台任务", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text(listError ?: "", color = p.textTertiary, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        MobButton("重试", onClick = {
                            listError = null
                            loaded = false
                            reloadKey++
                        })
                    }
                }
                jobs.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(p.selector),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(R.drawable.lucide_ic_terminal), null, tint = p.textCaption, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("暂无后台任务", color = p.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text("在会话中运行的后台任务会显示在这里", color = p.textTertiary, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
                shownJobs.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text("没有匹配的后台任务。", color = p.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text("请调整搜索关键词或清空搜索框", color = p.textTertiary, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (listError != null) {
                            item(key = "job-stream-error") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
                                        .clip(RoundedCornerShape(12.dp)).background(p.errorBg).border(1.dp, p.errorBorder, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(listError ?: "", color = p.errorSoft, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "重试",
                                        color = p.errorSoft,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { reloadKey++ }.padding(horizontal = 8.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                        items(shownJobs, key = { it.id }) { job ->
                            JobRow(
                                activity = activity,
                                sessionId = sessionId,
                                job = job,
                                now = now,
                                expanded = expandedId == job.id,
                                armed = armedId == job.id,
                                killing = killingId == job.id,
                                killFailed = killErrorId == job.id,
                                onToggle = {
                                    armedId = null
                                    expandedId = if (expandedId == job.id) null else job.id
                                },
                                onStop = { handleStop(job) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JobRow(
    activity: NativeClientActivity,
    sessionId: String,
    job: NativeJobView,
    now: Long,
    expanded: Boolean,
    armed: Boolean,
    killing: Boolean,
    killFailed: Boolean,
    onToggle: () -> Unit,
    onStop: () -> Unit,
) {
    val p = LocalDshPalette.current
    val effective = effectiveJobStatus(job)
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))
            .background(if (expanded) p.codeBg else Color.Transparent),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.size(20.dp).padding(top = 2.dp), contentAlignment = Alignment.Center) {
                when {
                    job.status == "running" || job.status == "stopping" -> {
                        CircularProgressIndicator(
                            color = if (job.status == "stopping") p.warn else p.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    effective == "failed" -> {
                        Box(Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).background(p.errorBg), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.size(11.dp))
                        }
                    }
                    job.status == "killed" -> {
                        Box(Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).background(p.selector), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.lucide_ic_stop_circle), null, tint = p.textTertiary, modifier = Modifier.size(12.dp))
                        }
                    }
                    else -> {
                        Box(Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).background(p.selector), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.lucide_ic_check), null, tint = p.textSecondary, modifier = Modifier.size(11.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = job.label,
                    color = if (job.status == "killed") p.textSecondary else p.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = jobStatusTimeSummary(job, now),
                    color = if (effective == "failed") p.errorSoft else p.textTertiary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    job.status == "stopping" -> {
                        Box(Modifier.height(44.dp).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                            Text("正在停止", color = p.textTertiary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
                        }
                    }
                    job.status == "running" && killFailed -> {
                        Box(Modifier.height(44.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                            Text("无法停止", color = p.error, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                    job.status == "running" -> {
                        JobStopButton(armed = armed, killing = killing, onClick = onStop)
                    }
                    else -> Unit
                }
                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(if (expanded) R.drawable.lucide_ic_chevron_down else R.drawable.lucide_ic_chevron_right),
                        contentDescription = if (expanded) "收起输出" else "展开输出",
                        tint = p.textTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        if (expanded) {
            JobOutputBlock(activity = activity, sessionId = sessionId, job = job)
        }
    }
}

@Composable
private fun JobStopButton(armed: Boolean, killing: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier.height(44.dp).clip(shape).clickable(enabled = !killing, onClick = onClick).padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.height(32.dp).clip(shape)
                .background(if (armed) p.warnTertiary else p.layer2)
                .border(1.dp, if (armed) p.warn else p.borderL3, shape)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = when {
                    killing -> "停止中…"
                    armed -> "确认停止"
                    else -> "停止"
                },
                color = when {
                    killing -> p.textTertiary
                    armed -> if (p.dark) p.warnSecondary else p.warn
                    else -> p.textSecondary
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun JobOutputBlock(activity: NativeClientActivity, sessionId: String, job: NativeJobView) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    var output by remember(job.id) { mutableStateOf("") }
    var lossy by remember(job.id) { mutableStateOf(false) }
    var streamError by remember(job.id) { mutableStateOf<String?>(null) }
    var connected by remember(job.id) { mutableStateOf(false) }
    var retryKey by remember(job.id) { mutableIntStateOf(0) }
    var copied by remember(job.id) { mutableStateOf(false) }
    var currentJob by remember(job.id) { mutableStateOf(job) }
    val scroll = rememberScrollState()
    var lastMax by remember(job.id) { mutableIntStateOf(0) }

    LaunchedEffect(job.id, activity.clientGeneration, retryKey) {
        var attempt = 0
        var offset = 0
        while (isActive) {
            var stream: DshStream? = null
            var retryable = false
            try {
                val s = withContext(Dispatchers.IO) { activity.openJobFollow(sessionId, job.id, offset) }
                stream = s
                streamError = null
                while (isActive) {
                    val event = withContext(Dispatchers.IO) { s.next(500) }
                    if (event is DshStreamEvent.Timeout) continue
                    when (event) {
                        is DshStreamEvent.Item -> {
                            val frame = runCatching { JSONObject(event.valueJson) }.getOrNull() ?: continue
                            when (frame.optString("type")) {
                                "opened" -> {
                                    connected = true
                                    parseNativeJob(frame.optJSONObject("job"))?.let { currentJob = it }
                                }
                                "output" -> {
                                    connected = true
                                    if (frame.optBoolean("lossy")) lossy = true
                                    val chunks = frame.optJSONArray("chunks")
                                    if (chunks != null) {
                                        val sb = StringBuilder(output)
                                        for (i in 0 until chunks.length()) {
                                            val chunk = chunks.optJSONObject(i) ?: continue
                                            if (chunk.optBoolean("gapBefore")) lossy = true
                                            val text = chunk.optString("text", "")
                                            if (text.isNotEmpty()) sb.append(text)
                                        }
                                        var merged = sb.toString()
                                        if (merged.length > 200_000) {
                                            merged = merged.takeLast(200_000)
                                            lossy = true
                                        }
                                        output = merged
                                    }
                                    val next = frame.optLong("next", 0L)
                                    if (next > 0L && next < Int.MAX_VALUE) offset = next.toInt()
                                }
                                "status" -> {
                                    connected = true
                                    parseNativeJob(frame.optJSONObject("job"))?.let { currentJob = it }
                                }
                            }
                        }
                        is DshStreamEvent.Error -> {
                            streamError = "实时输出流中断：${event.code}: ${event.message}"
                            retryable = currentJob.live
                            break
                        }
                        DshStreamEvent.End, DshStreamEvent.Closed -> {
                            retryable = currentJob.live
                            break
                        }
                        DshStreamEvent.Timeout -> Unit
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                streamError = "实时输出流中断：${t.message ?: t.javaClass.simpleName}"
                retryable = currentJob.live
            } finally {
                runCatching { stream?.shutdown() }
            }
            if (!isActive) break
            if (!retryable) break
            attempt++
            if (attempt > 5) break
            delay(minOf(500L shl minOf(attempt - 1, 3), 4000L))
        }
    }

    LaunchedEffect(output.length) {
        val target = scroll.maxValue
        if (target > lastMax && scroll.value >= lastMax - 64) scroll.scrollTo(target)
        lastMax = target
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    fun copyOutput() {
        if (output.isEmpty()) return
        runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("后台任务输出", output))
            copied = true
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("实时输出", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
            if (lossy) {
                Spacer(Modifier.width(8.dp))
                Text("部分较早输出已丢弃", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            if (output.isNotEmpty()) {
                AutoIconButton(
                    iconRes = R.drawable.lucide_ic_copy,
                    contentDescription = if (copied) "已复制输出" else "复制输出",
                    onClick = { copyOutput() },
                    tint = if (copied) p.accent else p.textTertiary,
                )
            }
            AutoIconButton(
                iconRes = R.drawable.lucide_ic_refresh_cw,
                contentDescription = "重新连接输出",
                onClick = {
                    streamError = null
                    retryKey++
                },
                tint = p.textTertiary,
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(12.dp))
                .background(p.inputMajor).border(1.dp, p.borderL2, RoundedCornerShape(12.dp)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 288.dp).verticalScroll(scroll).padding(12.dp),
            ) {
                if (streamError != null) {
                    Text(
                        text = streamError ?: "",
                        color = p.error,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                if (lossy) {
                    Text(
                        text = "……较早的输出已丢弃……",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                if (output.isNotEmpty()) {
                    Text(
                        text = output,
                        color = p.textPrimary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        fontFamily = DshCodeFontFamily,
                    )
                } else if (streamError == null) {
                    Text(
                        text = if (currentJob.live) { if (connected) "等待输出…" else "正在连接输出…" } else "（无输出）",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }
}

// ── 自动化任务：全屏页（列表 + 新建/编辑 + 运行记录）────────────────────────

internal data class NativeScheduleHistoryRecord(
    val scheduledAt: String,
    val deliveredAt: String,
    val targetSessionId: String,
    val prompt: String? = null,
)

internal data class ScheduleHistoryPage(
    val records: List<NativeScheduleHistoryRecord>,
    val nextBefore: String?,
    val pruned: Boolean,
    val unavailable: Boolean,
)

/** 运行记录 prompt 超过阈值才显示展开/收起，避免短 prompt 占控件。 */
internal fun scheduleHistoryPromptCanExpand(prompt: String?, maxChars: Int = 90): Boolean =
    prompt.orEmpty().trim().length > maxChars

internal fun parseScheduleHistoryPage(obj: JSONObject?): ScheduleHistoryPage {
    val arr = obj?.optJSONArray("records") ?: JSONArray()
    val records = ArrayList<NativeScheduleHistoryRecord>(arr.length())
    for (i in 0 until arr.length()) {
        val r = arr.optJSONObject(i) ?: continue
        records += NativeScheduleHistoryRecord(
            scheduledAt = jobStr(r, "scheduledAt"),
            deliveredAt = jobStr(r, "deliveredAt"),
            targetSessionId = jobStr(r, "targetSessionId"),
            prompt = jobStr(r, "prompt").takeIf { it.isNotEmpty() },
        )
    }
    return ScheduleHistoryPage(
        records = records,
        nextBefore = jobStr(obj, "nextBefore").takeIf { it.isNotBlank() },
        pruned = obj?.optBoolean("earlierRecordsPruned") ?: false,
        unavailable = obj?.optBoolean("earlierRecordsUnavailable") ?: false,
    )
}

/** 旧记录页追加在当前（较新）记录之后；下一页由 Host 的 before 游标保证不重叠。 */
internal fun appendScheduleHistory(
    existing: List<NativeScheduleHistoryRecord>,
    older: List<NativeScheduleHistoryRecord>,
): List<NativeScheduleHistoryRecord> = existing + older


/** 运行记录自动刷新只覆盖首 20 条；已加载更早分页时保留现有列表，避免新页与旧页合并/保留策略冲突。 */
internal fun shouldAutoRefreshScheduleHistory(loadedRecords: Int, pageLimit: Int = 20): Boolean =
    loadedRecords in 0..pageLimit

/** 自动化任务实时轮询结果：无变化 / 外部更新需刷新 / 任务已不存在。 */
internal enum class AutomationLivePollOutcome { UNCHANGED, REFRESH, MISSING }

internal fun automationLivePollOutcome(currentUpdatedAt: String?, remoteFound: Boolean, remoteUpdatedAt: String?): AutomationLivePollOutcome =
    when {
        !remoteFound -> AutomationLivePollOutcome.MISSING
        currentUpdatedAt == remoteUpdatedAt -> AutomationLivePollOutcome.UNCHANGED
        else -> AutomationLivePollOutcome.REFRESH
    }

/** schedule/deliveryLimits 返回的新会话最小运行间隔（秒）。 */
internal data class ScheduleDeliveryLimits(val newSessionIntervalSeconds: Int)

internal fun parseScheduleDeliveryLimits(value: Any?): ScheduleDeliveryLimits? {
    val obj = value as? JSONObject ?: return null
    val seconds = obj.optLong("newSessionIntervalSeconds", -1L)
    if (seconds <= 0L || seconds > Int.MAX_VALUE) return null
    return ScheduleDeliveryLimits(seconds.toInt())
}

/** 最小运行间隔的移动端短文案：整小时用小时，整分钟用分钟，其余用秒。 */
internal fun scheduleIntervalLabel(seconds: Int): String {
    if (seconds <= 0) return "未知"
    return when {
        seconds % 3600 == 0 -> (seconds / 3600).toString() + " 小时"
        seconds % 60 == 0 -> (seconds / 60).toString() + " 分钟"
        else -> seconds.toString() + " 秒"
    }
}

internal data class ScheduleDeleteInactiveOutcome(
    val deleted: Int = 0,
    val error: String? = null,
)

/** 解析 schedule/deleteInactive 的完整 envelope；成功返回清除的已结束任务数，否则返回可展示错误。 */
internal fun parseScheduleDeleteInactiveEnvelope(raw: String?): ScheduleDeleteInactiveOutcome {
    val root = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return ScheduleDeleteInactiveOutcome(error = "清除任务响应格式异常")
    if (!root.optBoolean("ok", false)) {
        val error = root.optJSONObject("error")
        val message = error?.optString("message").orEmpty().trim()
        return ScheduleDeleteInactiveOutcome(error = message.ifBlank { "清除任务失败，请稍后重试" })
    }
    val value = root.opt("value")
    val deleted = when (value) {
        is JSONObject -> value.optInt("deleted", 0)
        is Number -> value.toInt()
        else -> 0
    }.coerceAtLeast(0)
    return ScheduleDeleteInactiveOutcome(deleted = deleted)
}

internal fun scheduleHistoryRequest(id: String, limit: Int = 20, before: String? = null): JSONObject {
    val request = JSONObject().put("id", id).put("limit", limit)
    if (!before.isNullOrBlank()) request.put("before", before)
    return JSONObject().put("request", request)
}

private data class AutoRetention(val days: Int, val records: Int)

private enum class AutoPicker { Repeat, Target, Zone, Date, Time }

private fun putExpectedUpdatedAt(request: JSONObject, updatedAt: String?) {
    if (updatedAt != null) request.put("expectedUpdatedAt", updatedAt) else request.put("expectedUpdatedAt", JSONObject.NULL)
}

private fun shortId(id: String?): String {
    val s = id?.trim().orEmpty()
    return if (s.length > 12) s.take(10) + "…" else s
}

private fun targetOptionLabel(kind: String): String = when (kind) {
    "session" -> "当前关联会话"
    "new" -> "每次新建会话"
    else -> "新建会话并复用"
}

private fun targetOptionHelp(kind: String): String = when (kind) {
    "session" -> "每次运行都发送到当前关联会话"
    "new" -> "每次运行都创建独立会话"
    else -> "首次运行时创建，之后沿用这个会话"
}

private fun detailNextRunLine(entry: NativeScheduleEntry, nowMillis: Long): String {
    return when (entry.status) {
        "active" -> {
            val next = entry.nextRunAt
            if (next.isBlank()) "下次运行：待定" else "下次运行 ${formatScheduleAbsolute(next, nowMillis)} (${formatScheduleRelative(next, nowMillis)})"
        }
        "paused" -> "已暂停"
        "ended" -> "已结束"
        else -> entry.status
    }
}

private fun defaultCronTemplate(draft: AutoDraft): String {
    val time = parseEditableTime(draft.time) ?: LocalTime.of(9, 0)
    return "${time.minute} ${time.hour} * * *"
}

@Composable
private fun AutoMenuItem(
    iconRes: Int,
    title: String,
    onClick: () -> Unit,
    subtitle: String = "",
    enabled: Boolean = true,
    danger: Boolean = false,
    selected: Boolean = false,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != 0) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = when {
                    !enabled -> p.textCaption.copy(alpha = 0.5f)
                    danger -> p.error
                    else -> p.textSecondary
                },
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = when {
                    !enabled -> p.textTertiary.copy(alpha = 0.65f)
                    danger -> p.error
                    else -> p.textPrimary
                },
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = if (enabled) p.textTertiary else p.textCaption, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(painterResource(R.drawable.lucide_ic_check), contentDescription = "已选择", tint = p.accent, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun AutoSectionTitle(text: String) {
    Text(text, color = LocalDshPalette.current.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun AutoDetailTab(text: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    Column(
        modifier = Modifier.height(44.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text, color = if (selected) p.accent else p.textTertiary, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.width(22.dp).height(2.dp).clip(RoundedCornerShape(2.dp)).background(if (selected) p.accent else Color.Transparent))
    }
}

@Composable
private fun AutoInlineNotice(
    text: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    error: Boolean = true,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (error) p.errorBg else p.selector)
            .border(1.dp, if (error) p.errorBorder else p.borderL2, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error) {
            Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = if (error) p.errorSoft else p.textSecondary, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
        if (actionText != null && onAction != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = actionText,
                color = if (error) p.errorSoft else p.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun AutoCreateSplitButton(onCreate: () -> Unit, onOpenMenu: () -> Unit) {
    val p = LocalDshPalette.current
    val leftShape = RoundedCornerShape(12.dp, 0.dp, 0.dp, 12.dp)
    val rightShape = RoundedCornerShape(0.dp, 12.dp, 12.dp, 0.dp)
    Row(Modifier.height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.fillMaxHeight().clip(leftShape).clickable(onClick = onCreate).padding(horizontal = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.height(36.dp).clip(leftShape).background(p.primaryButton).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_plus), null, tint = p.primaryButtonText, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text("新建", color = p.primaryButtonText, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
        Box(Modifier.width(1.dp).height(18.dp).background(p.primaryButtonText.copy(alpha = 0.3f)))
        Box(
            modifier = Modifier.fillMaxHeight().clip(rightShape).clickable(onClick = onOpenMenu).padding(horizontal = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.height(36.dp).clip(rightShape).background(p.primaryButton).padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.lucide_ic_chevron_down), null, tint = p.primaryButtonText, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun AutoScheduleRow(entry: NativeScheduleEntry, nowMillis: Long, onClick: () -> Unit) {
    val p = LocalDshPalette.current
    val dim = entry.status == "ended"
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(18.dp).padding(top = 2.dp), contentAlignment = Alignment.TopStart) {
            Icon(
                painter = painterResource(R.drawable.lucide_ic_clock),
                contentDescription = null,
                tint = if (dim) p.textCaption else p.textTertiary,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.title,
                color = if (dim) p.textTertiary else p.textPrimary,
                fontSize = 14.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = scheduleRowSummary(entry, nowMillis),
                color = if (dim) p.textCaption else p.textTertiary,
                fontSize = 13.sp,
                lineHeight = 21.sp,
            )
        }
    }
}

@Composable
internal fun NativeAutomationScreen(
    activity: NativeClientActivity,
    onClose: () -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<List<NativeScheduleEntry>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("active") }
    var query by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var createMenu by remember { mutableStateOf(false) }
    var recommendOpen by remember { mutableStateOf(false) }
    var sessionBusy by remember { mutableStateOf(false) }
    var clearingEnded by remember { mutableStateOf(false) }
    var clearEndedConfirm by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val detailOpen = creating || selectedId != null
    val selected = selectedId?.let { id -> catalog?.firstOrNull { it.id == id } }

    BackHandler(enabled = !detailOpen) { onClose() }

    LaunchedEffect(Unit) {
        while (isActive) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2600)
            toast = null
        }
    }
    LaunchedEffect(reloadKey, activity.clientGeneration) {
        loading = true
        try {
            val list = withContext(Dispatchers.IO) { loadScheduleCatalog(activity) }
            catalog = list
            loadError = null
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            loadError = t.message ?: t.javaClass.simpleName
        } finally {
            loading = false
        }
    }
    LaunchedEffect(detailOpen, activity.clientGeneration) {
        if (detailOpen) return@LaunchedEffect
        while (isActive) {
            delay(5_000)
            val list = withContext(Dispatchers.IO) {
                runCatching { loadScheduleCatalog(activity) }.getOrNull()
            } ?: continue
            catalog = list
            loadError = null
        }
    }
    LaunchedEffect(catalog, selectedId) {
        val id = selectedId ?: return@LaunchedEffect
        val list = catalog ?: return@LaunchedEffect
        if (list.none { it.id == id }) {
            selectedId = null
            creating = false
            loadError = null
            toast = "任务已不可用，可能已被删除"
        }
    }

    fun upsert(entry: NativeScheduleEntry) {
        val current = catalog.orEmpty()
        val exists = current.any { it.id == entry.id }
        catalog = if (exists) current.map { if (it.id == entry.id) entry else it } else listOf(entry) + current
    }

    fun openInSession(prompt: String = "请根据需求创建一个自动化任务。") {
        if (sessionBusy) return
        sessionBusy = true
        scope.launch {
            try {
                val sid = withContext(Dispatchers.IO) {
                    val created = activity.createSession(null)
                    runCatching { activity.sendPrompt(created, prompt) }
                    created
                }
                onOpenSession(sid)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                toast = "无法创建会话：${t.message ?: t.javaClass.simpleName}"
            } finally {
                sessionBusy = false
            }
        }
    }

    fun clearEndedTasks() {
        if (clearingEnded) return
        clearingEnded = true
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    activity.rpcEnvelopeRaw("schedule/deleteInactive", "{}")
                }
                val outcome = parseScheduleDeleteInactiveEnvelope(raw)
                clearingEnded = false
                clearEndedConfirm = false
                if (outcome.error != null) {
                    toast = outcome.error
                } else {
                    toast = when (outcome.deleted) {
                        0 -> "没有可清理的已结束任务"
                        1 -> "已清除 1 个已结束任务"
                        else -> "已清除 " + outcome.deleted + " 个已结束任务"
                    }
                    catalog = catalog?.filter { it.status != "ended" }
                    reloadKey++
                }
            } catch (ce: CancellationException) {
                clearingEnded = false
                throw ce
            } catch (t: Throwable) {
                clearingEnded = false
                clearEndedConfirm = false
                toast = "清除任务失败：" + (t.message ?: t.javaClass.simpleName)
            }
        }
    }

    val endedCount = catalog.orEmpty().count { it.status == "ended" }
    val filtered = catalog.orEmpty().filter { entry ->
        (filter == "all" || entry.status == filter) &&
            (query.isBlank() || entry.title.contains(query.trim(), ignoreCase = true) ||
                entry.prompt.contains(query.trim(), ignoreCase = true) || entry.id.contains(query.trim(), ignoreCase = true))
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AutoIconButton(R.drawable.lucide_ic_panel_left, "返回", onClose)
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "自动化任务",
                    color = p.textPrimary,
                    fontSize = 20.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                AutoCreateSplitButton(
                    onCreate = {
                        createMenu = false
                        selectedId = null
                        creating = true
                    },
                    onOpenMenu = { createMenu = !createMenu },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf("active" to "已开启", "paused" to "已暂停", "ended" to "已结束", "all" to "全部").forEachIndexed { index, (value, label) ->
                    if (index > 0) Spacer(Modifier.width(6.dp))
                    AutoFilterTab(text = label, selected = filter == value, onClick = { filter = value })
                }
            }
            Spacer(Modifier.height(10.dp))
            if (endedCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (clearingEnded) "正在清理已结束任务…" else "清除已结束任务（$endedCount）",
                        color = if (clearingEnded) p.textTertiary else p.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !clearingEnded) { clearEndedConfirm = true }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
            AutoSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索自动化任务",
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(12.dp))

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    loading && catalog == null -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("正在加载任务…", color = p.textTertiary, fontSize = 13.sp)
                        }
                    }
                    catalog == null && loadError != null -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(painterResource(R.drawable.lucide_ic_triangle_alert), null, tint = p.error, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("无法加载任务", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(6.dp))
                            Text(loadError ?: "", color = p.textTertiary, fontSize = 13.sp, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(16.dp))
                            MobButton("重试", onClick = { loadError = null; reloadKey++ })
                        }
                    }
                    filter == "active" && filtered.isEmpty() && query.isBlank() && (catalog?.isEmpty() == true) -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Box(
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(p.selector),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(painterResource(R.drawable.lucide_ic_clock), null, tint = p.textCaption, modifier = Modifier.size(26.dp))
                            }
                            Spacer(Modifier.height(14.dp))
                            Text("还没有自动化任务", color = p.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(6.dp))
                            Text("在会话中创建的任务会显示在这里", color = p.textTertiary, fontSize = 12.sp, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(16.dp))
                            MobButton("新建自动化任务", onClick = { selectedId = null; creating = true }, primary = false, iconRes = R.drawable.lucide_ic_plus)
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 32.dp),
                        ) {
                            if (loadError != null) {
                                item(key = "load-error") {
                                    AutoInlineNotice(
                                        text = "刷新失败：${loadError ?: ""}",
                                        actionText = "重试",
                                        onAction = { loadError = null; reloadKey++ },
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                }
                            }
                            if (filtered.isEmpty()) {
                                item(key = "empty") {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(top = 36.dp, bottom = 24.dp, start = 4.dp, end = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        val title = when {
                                            query.isNotBlank() -> "没有匹配的自动化任务"
                                            filter == "paused" -> "没有已暂停的自动化任务"
                                            filter == "ended" -> "没有已结束的自动化任务"
                                            filter == "active" -> "没有已开启的自动化任务"
                                            else -> "还没有自动化任务"
                                        }
                                        Text(title, color = p.textTertiary, fontSize = 14.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
                                        Spacer(Modifier.height(12.dp))
                                        MobButton("新建自动化任务", onClick = { selectedId = null; creating = true }, primary = false, iconRes = R.drawable.lucide_ic_plus)
                                    }
                                }
                            } else {
                                items(filtered, key = { it.id }) { entry ->
                                    AutoScheduleRow(
                                        entry = entry,
                                        nowMillis = now,
                                        onClick = {
                                            createMenu = false
                                            creating = false
                                            selectedId = entry.id
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (detailOpen && (creating || selected != null)) {
            AutoTaskDetail(
                activity = activity,
                initialTask = if (creating) null else selected,
                onBack = {
                    creating = false
                    selectedId = null
                    reloadKey++
                },
                onCreated = { entry ->
                    upsert(entry)
                    creating = false
                    selectedId = entry.id
                    toast = "任务已创建"
                },
                onUpdated = { entry -> upsert(entry) },
                onDeleted = { id ->
                    catalog = catalog.orEmpty().filterNot { it.id == id }
                    selectedId = null
                    creating = false
                    toast = "任务已删除"
                    reloadKey++
                },
                onToast = { toast = it },
                onOpenSession = onOpenSession,
            )
        }

        if (createMenu && !detailOpen) {
            Box(
                modifier = Modifier.fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = { createMenu = false }),
            ) {
                Column(
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 96.dp, end = 20.dp)
                        .widthIn(min = 200.dp, max = 300.dp).clip(RoundedCornerShape(16.dp))
                        .background(p.menuSurface).border(1.dp, p.borderL2, RoundedCornerShape(16.dp))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
                ) {
                    AutoMenuItem(
                        iconRes = R.drawable.lucide_ic_message_circle,
                        title = if (sessionBusy) "正在打开会话…" else "在会话中创建",
                        subtitle = "打开新会话并让智能体创建任务",
                        enabled = !sessionBusy,
                        onClick = {
                            createMenu = false
                            openInSession()
                        },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
                    AutoMenuItem(
                        iconRes = R.drawable.lucide_ic_sparkle,
                        title = "推荐任务",
                        subtitle = "从常用自动化模板开始",
                        onClick = {
                            createMenu = false
                            recommendOpen = true
                        },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
                    AutoMenuItem(
                        iconRes = R.drawable.lucide_ic_pencil,
                        title = "手动创建",
                        subtitle = "填写表单直接创建任务",
                        onClick = {
                            createMenu = false
                            selectedId = null
                            creating = true
                        },
                    )
                }
            }
        }

        if (recommendOpen) {
            AutoRecommendDialog(
                onPick = { recommendation ->
                    recommendOpen = false
                    openInSession(recommendation.prompt)
                },
                onDismiss = { recommendOpen = false },
            )
        }

        if (clearEndedConfirm) {
            MobConfirmDialog(
                title = "清除 $endedCount 个已结束任务？",
                body = "这些任务及其运行记录将被永久删除，已开启或已暂停的任务、原会话和已排队消息等不受影响。",
                confirmText = if (clearingEnded) "正在清理…" else "确认清除",
                onConfirm = { if (!clearingEnded) clearEndedTasks() },
                onDismiss = { if (!clearingEnded) clearEndedConfirm = false },
                danger = true,
            )
        }
        toast?.let { message ->
            Box(
                modifier = Modifier.fillMaxSize().padding(bottom = if (detailOpen) 92.dp else 28.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Text(
                    text = message,
                    color = if (p.dark) p.textPrimary else Color.White,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (p.dark) p.elevated else Color(0xE60F1115))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
private fun AutoTaskDetail(
    activity: NativeClientActivity,
    initialTask: NativeScheduleEntry?,
    onBack: () -> Unit,
    onCreated: (NativeScheduleEntry) -> Unit,
    onUpdated: (NativeScheduleEntry) -> Unit,
    onDeleted: (String) -> Unit,
    onToast: (String) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val taskKey = initialTask?.id ?: "__new__"
    var base by remember(taskKey) { mutableStateOf(initialTask) }
    var draft by remember(taskKey) { mutableStateOf(initialTask?.let { draftFromEntry(it) } ?: newAutoDraft()) }
    var detailTab by remember(taskKey) { mutableStateOf("rule") }
    var busy by remember(taskKey) { mutableStateOf(false) }
    var formError by remember(taskKey) { mutableStateOf<String?>(null) }
    var conflict by remember(taskKey) { mutableStateOf(false) }
    var missing by remember(taskKey) { mutableStateOf(false) }
    var remoteChanged by remember(taskKey) { mutableStateOf(false) }
    var showDeleteConfirm by remember(taskKey) { mutableStateOf(false) }
    var showMoreMenu by remember(taskKey) { mutableStateOf(false) }
    var picker by remember(taskKey) { mutableStateOf<AutoPicker?>(null) }
    var cwdPickerOpen by remember(taskKey) { mutableStateOf(false) }
    var presetPickerOpen by remember(taskKey) { mutableStateOf(false) }
    var deliveryLimits by remember(taskKey) { mutableStateOf<ScheduleDeliveryLimits?>(null) }
    var deliveryLimitsLoading by remember(taskKey) { mutableStateOf(true) }
    var deliveryLimitsError by remember(taskKey) { mutableStateOf<String?>(null) }
    var deliveryLimitsReload by remember(taskKey) { mutableIntStateOf(0) }
    LaunchedEffect(taskKey, deliveryLimitsReload) {
        deliveryLimitsLoading = true
        deliveryLimitsError = null
        val call = withContext(Dispatchers.IO) {
            scheduleRpc(activity, "schedule/deliveryLimits", JSONObject())
        }
        when (call) {
            is AutoCall.Ok -> {
                val limits = parseScheduleDeliveryLimits(call.value)
                if (limits != null) {
                    deliveryLimits = limits
                } else {
                    deliveryLimitsError = "无法读取运行间隔限制（响应格式异常）"
                }
            }
            is AutoCall.Err -> deliveryLimitsError = "无法读取运行间隔限制：" + scheduleFailureMessage(call)
        }
        deliveryLimitsLoading = false
    }
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var historyLoading by remember(taskKey) { mutableStateOf(false) }
    var historyError by remember(taskKey) { mutableStateOf<String?>(null) }
    var historyRecords by remember(taskKey) { mutableStateOf<List<NativeScheduleHistoryRecord>?>(null) }
    var historyRetention by remember(taskKey) { mutableStateOf<AutoRetention?>(null) }
    var historyPruned by remember(taskKey) { mutableStateOf(false) }
    var historyUnavailable by remember(taskKey) { mutableStateOf(false) }
    var historyReload by remember(taskKey) { mutableIntStateOf(0) }
    var historyNextBefore by remember(taskKey) { mutableStateOf<String?>(null) }
    var historyLoadingMore by remember(taskKey) { mutableStateOf(false) }
    var historyMoreError by remember(taskKey) { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()

    BackHandler { onBack() }

    LaunchedEffect(Unit) {
        while (isActive) {
            clockNow = System.currentTimeMillis()
            delay(15_000)
        }
    }

    LaunchedEffect(base?.id, detailTab, historyReload, activity.clientGeneration) {
        val task = base
        if (task == null || detailTab != "records") return@LaunchedEffect
        historyLoading = true
        historyError = null
        historyNextBefore = null
        historyMoreError = null
        historyLoadingMore = false
        try {
            val call = withContext(Dispatchers.IO) {
                scheduleRpc(activity, "schedule/history", JSONObject().put("request", JSONObject().put("id", task.id).put("limit", 20)))
            }
            when (call) {
                is AutoCall.Err -> {
                    historyError = scheduleFailureMessage(call)
                    historyRecords = null
                }
                is AutoCall.Ok -> {
                    val obj = call.value as? JSONObject
                    when (obj?.optString("code").orEmpty()) {
                        "schedule_not_found" -> {
                            historyError = "任务已不可用，可能已被删除"
                            historyRecords = null
                        }
                        "delivery_cursor_not_found" -> {
                            historyError = "记录已更新，请重试"
                            historyRecords = null
                        }
                        else -> {
                            val page = parseScheduleHistoryPage(obj)
                            historyRecords = page.records
                            historyNextBefore = page.nextBefore
                            historyPruned = page.pruned
                            historyUnavailable = page.unavailable
                            val retention = obj?.optJSONObject("retention")
                            historyRetention = if (retention != null) AutoRetention(retention.optInt("days", 0), retention.optInt("records", 0)) else null
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            historyError = t.message ?: t.javaClass.simpleName
            historyRecords = null
        } finally {
            historyLoading = false
        }
    }

    // 运行记录页前台静默刷新：仅首 20 条且未在加载更多时替换；用户已加载更早分页则保持不动，避免破坏分页。
    LaunchedEffect(base?.id, detailTab, activity.clientGeneration) {
        if (detailTab != "records") return@LaunchedEffect
        while (isActive) {
            delay(5_000)
            val task = base ?: continue
            if (historyLoading || historyLoadingMore) continue
            val current = historyRecords ?: continue
            if (!shouldAutoRefreshScheduleHistory(current.size)) continue
            val startedReload = historyReload
            val startedRecords = historyRecords
            val call = withContext(Dispatchers.IO) {
                scheduleRpc(activity, "schedule/history", scheduleHistoryRequest(task.id, limit = 20))
            }
            if (historyLoading || historyLoadingMore || historyReload != startedReload || historyRecords != startedRecords) continue
            when (call) {
                is AutoCall.Err -> Unit
                is AutoCall.Ok -> {
                    val obj = call.value as? JSONObject ?: continue
                    if (obj.optString("code").isNotEmpty()) continue
                    val page = parseScheduleHistoryPage(obj)
                    if (page.records != historyRecords) {
                        historyRecords = page.records
                        historyNextBefore = page.nextBefore
                        historyPruned = page.pruned
                        historyUnavailable = page.unavailable
                        val retention = obj.optJSONObject("retention")
                        historyRetention = if (retention != null) AutoRetention(retention.optInt("days", 0), retention.optInt("records", 0)) else null
                    }
                }
            }
        }
    }

    fun loadMoreHistory() {
        val task = base ?: return
        val before = historyNextBefore ?: return
        if (historyLoadingMore) return
        historyLoadingMore = true
        historyMoreError = null
        scope.launch {
            try {
                val call = withContext(Dispatchers.IO) {
                    scheduleRpc(activity, "schedule/history", scheduleHistoryRequest(task.id, before = before))
                }
                when (call) {
                    is AutoCall.Err -> historyMoreError = scheduleFailureMessage(call)
                    is AutoCall.Ok -> {
                        val obj = call.value as? JSONObject
                        when (obj?.optString("code").orEmpty()) {
                            "schedule_not_found" -> historyMoreError = "任务已不可用，可能已被删除"
                            "delivery_cursor_not_found" -> historyMoreError = "记录游标已失效，请点击「刷新」后重试"
                            else -> {
                                val page = parseScheduleHistoryPage(obj)
                                historyRecords = appendScheduleHistory(historyRecords.orEmpty(), page.records)
                                historyNextBefore = page.nextBefore
                                historyPruned = historyPruned || page.pruned
                                historyUnavailable = historyUnavailable || page.unavailable
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                historyMoreError = t.message ?: t.javaClass.simpleName
            } finally {
                historyLoadingMore = false
            }
        }
    }

    val originalDraft = base?.let { draftFromEntry(it) } ?: newAutoDraft()
    val isNew = base == null
    val dirty = if (isNew) draft != newAutoDraft() else draftDirty(draft, originalDraft)
    val executionActive = base?.executionActive == true
    val isActiveTask = base?.status == "active"
    val floorMs = parseIsoMillis(base?.deliveryFloorEndsAt)
    val floorFuture = floorMs != null && floorMs > clockNow
    val pauseEnabled = !busy && !dirty && !executionActive && base != null && base?.status != "ended"
    val runHeld = busy || dirty || executionActive || floorFuture
    val deleteHeld = busy || dirty || executionActive
    val runHint = when {
        executionActive -> "此任务已排队或执行中，请在会话中管理任务"
        dirty -> "请先保存修改"
        floorFuture -> "未满最小运行间隔，${formatScheduleAbsolute(base?.deliveryFloorEndsAt, clockNow)} 后可立即执行"
        else -> ""
    }
    val saveEnabled = !busy && if (isNew) dirty && draft.title.isNotBlank() && draft.prompt.isNotBlank() else dirty

    LaunchedEffect(taskKey, activity.clientGeneration) {
        if (isNew) return@LaunchedEffect
        while (isActive) {
            delay(5_000)
            if (busy) continue
            val checkedBase = base ?: continue
            val list = withContext(Dispatchers.IO) {
                runCatching { loadScheduleCatalog(activity) }.getOrNull()
            } ?: continue
            if (busy) continue
            val latestBase = base ?: continue
            if (latestBase.id != checkedBase.id || latestBase.updatedAt != checkedBase.updatedAt) continue
            val dirtyNow = draftDirty(draft, draftFromEntry(latestBase))
            val remote = list.firstOrNull { it.id == latestBase.id }
            when (automationLivePollOutcome(latestBase.updatedAt, remote != null, remote?.updatedAt)) {
                AutomationLivePollOutcome.UNCHANGED -> Unit
                AutomationLivePollOutcome.MISSING -> {
                    if (dirtyNow) {
                        remoteChanged = true
                    } else {
                        missing = true
                        conflict = false
                        remoteChanged = false
                        formError = "任务已不存在（可能在其他端被删除）"
                    }
                }
                AutomationLivePollOutcome.REFRESH -> {
                    if (dirtyNow) {
                        remoteChanged = true
                    } else if (remote != null) {
                        base = remote
                        draft = draftFromEntry(remote)
                        missing = false
                        conflict = false
                        remoteChanged = false
                        formError = null
                        onUpdated(remote)
                        onToast("已同步其他端的任务更新")
                    }
                }
            }
        }
    }

    fun clearError() {
        formError = null
        conflict = false
        missing = false
        remoteChanged = false
    }

    fun applyEditOutcome(call: AutoCall, successToast: String) {
        when (call) {
            is AutoCall.Err -> formError = scheduleFailureMessage(call)
            is AutoCall.Ok -> {
                when (valueCode(call.value)) {
                    "schedule_conflict" -> {
                        formError = scheduleFailureMessage(AutoCall.Err("schedule_conflict", "", null))
                        conflict = true
                        missing = false
                    }
                    "schedule_not_found" -> {
                        formError = scheduleFailureMessage(AutoCall.Err("schedule_not_found", "", null))
                        missing = true
                        conflict = false
                    }
                    else -> {
                        val entry = parseNativeScheduleEntry(call.value as? JSONObject)
                        if (entry == null) {
                            formError = "操作结果异常，请重试"
                        } else {
                            base = entry
                            draft = draftFromEntry(entry)
                            clearError()
                            onUpdated(entry)
                            onToast(successToast)
                        }
                    }
                }
            }
        }
    }

    fun save() {
        if (busy) return
        focusManager.clearFocus()
        val basics = validateDraftBasics(draft)
        if (basics != null) {
            formError = basics
            conflict = false
            missing = false
            return
        }
        val nowMs = System.currentTimeMillis()
        busy = true
        clearError()
        scope.launch {
            try {
                val current = base
                if (current == null) {
                    val timing = buildTiming(draft, nowMs)
                    if (timing is TimingBuild.Err) {
                        formError = timing.message
                        return@launch
                    }
                    val request = JSONObject()
                        .put("title", draft.title.trim())
                        .put("prompt", draft.prompt.trim())
                        .put("timing", (timing as TimingBuild.Ok).timing)
                        .put("target", buildTargetPayload(draft))
                    val call = withContext(Dispatchers.IO) { scheduleRpc(activity, "schedule/create", JSONObject().put("request", request)) }
                    when (call) {
                        is AutoCall.Err -> formError = scheduleFailureMessage(call)
                        is AutoCall.Ok -> {
                            val entry = parseNativeScheduleEntry(call.value as? JSONObject)
                            if (entry == null) {
                                formError = "创建结果异常，请刷新后重试"
                            } else {
                                onCreated(entry)
                            }
                        }
                    }
                } else {
                    val patch = JSONObject()
                    if (draft.title.trim() != current.title.trim()) patch.put("title", draft.title.trim())
                    if (draft.prompt.trim() != current.prompt.trim()) patch.put("prompt", draft.prompt.trim())
                    if (draftTargetKey(draft) != draftTargetKey(originalDraft)) patch.put("target", buildTargetPayload(draft))
                    if (draftTimingKey(draft) != draftTimingKey(originalDraft)) {
                        when (val timing = buildTiming(draft, nowMs)) {
                            is TimingBuild.Err -> {
                                formError = timing.message
                                return@launch
                            }
                            is TimingBuild.Ok -> patch.put("timing", timing.timing)
                        }
                    }
                    if (patch.length() == 0) {
                        onToast("没有需要保存的修改")
                        return@launch
                    }
                    val request = JSONObject().put("id", current.id).put("action", "update").put("patch", patch)
                    putExpectedUpdatedAt(request, current.updatedAt)
                    val call = withContext(Dispatchers.IO) { scheduleRpc(activity, "schedule/edit", JSONObject().put("request", request)) }
                    applyEditOutcome(call, "已保存")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                formError = t.message ?: t.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    fun toggleActive() {
        val task = base ?: return
        if (busy || dirty || task.status == "ended" || task.executionActive) return
        busy = true
        clearError()
        scope.launch {
            try {
                val active = task.status != "active"
                val request = JSONObject().put("id", task.id).put("action", "update")
                    .put("patch", JSONObject().put("active", active))
                putExpectedUpdatedAt(request, task.updatedAt)
                val call = withContext(Dispatchers.IO) { scheduleRpc(activity, "schedule/edit", JSONObject().put("request", request)) }
                applyEditOutcome(call, if (active) "已恢复任务" else "已暂停任务")
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                formError = t.message ?: t.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    fun runNow() {
        val task = base ?: return
        if (busy || dirty || task.executionActive) return
        showMoreMenu = false
        busy = true
        clearError()
        scope.launch {
            try {
                val request = JSONObject().put("request", JSONObject().put("id", task.id))
                val call = withContext(Dispatchers.IO) { scheduleRpc(activity, "schedule/run", request) }
                when (call) {
                    is AutoCall.Err -> formError = scheduleFailureMessage(call)
                    is AutoCall.Ok -> {
                        when (valueCode(call.value)) {
                            "schedule_execution_pending" -> onToast("此任务已排队、执行中或刚执行过，请稍后再试")
                            "schedule_not_found" -> {
                                formError = scheduleFailureMessage(AutoCall.Err("schedule_not_found", "", null))
                                missing = true
                                conflict = false
                            }
                            else -> {
                                val entry = parseNativeScheduleEntry(call.value as? JSONObject)
                                if (entry != null) {
                                    base = entry
                                    draft = draftFromEntry(entry)
                                    onUpdated(entry)
                                }
                                clearError()
                                onToast("已立即运行")
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                formError = t.message ?: t.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    fun performDelete() {
        val task = base ?: return
        showDeleteConfirm = false
        if (busy) return
        busy = true
        clearError()
        scope.launch {
            try {
                val request = JSONObject().put("id", task.id).put("action", "delete")
                putExpectedUpdatedAt(request, task.updatedAt)
                val call = withContext(Dispatchers.IO) { scheduleRpc(activity, "schedule/edit", JSONObject().put("request", request)) }
                when (call) {
                    is AutoCall.Err -> formError = scheduleFailureMessage(call)
                    is AutoCall.Ok -> {
                        val obj = call.value as? JSONObject
                        if (obj?.optBoolean("deleted") == true) {
                            onDeleted(task.id)
                        } else {
                            when (obj?.optString("code").orEmpty()) {
                                "schedule_conflict" -> {
                                    formError = scheduleFailureMessage(AutoCall.Err("schedule_conflict", "", null))
                                    conflict = true
                                    missing = false
                                }
                                "schedule_not_found" -> {
                                    formError = scheduleFailureMessage(AutoCall.Err("schedule_not_found", "", null))
                                    missing = true
                                    conflict = false
                                }
                                else -> formError = "无法删除任务，请重试"
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                formError = t.message ?: t.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    fun reloadLatest() {
        val task = base ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { loadScheduleCatalog(activity) }
                val latest = list.firstOrNull { it.id == task.id }
                if (latest == null) {
                    formError = "任务已不可用，可能已被删除"
                    missing = true
                    conflict = false
                } else {
                    base = latest
                    draft = draftFromEntry(latest)
                    clearError()
                    onUpdated(latest)
                    onToast("已加载最新任务")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                formError = t.message ?: t.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(p.bgBase)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AutoIconButton(R.drawable.lucide_ic_chevron_left, "返回任务列表", { focusManager.clearFocus(); onBack() })
                if (base == null) {
                    Text(
                        "新建自动化任务",
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                    Spacer(Modifier.width(44.dp))
                } else {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        AutoDetailTab("规则", detailTab == "rule") {
                            detailTab = "rule"
                            showMoreMenu = false
                        }
                        Spacer(Modifier.width(6.dp))
                        AutoDetailTab("任务运行记录", detailTab == "records") {
                            detailTab = "records"
                            showMoreMenu = false
                        }
                    }
                    AutoIconButton(
                        iconRes = if (isActiveTask) R.drawable.lucide_ic_pause else R.drawable.lucide_ic_play,
                        contentDescription = if (isActiveTask) "暂停任务" else "恢复任务",
                        onClick = { toggleActive() },
                        enabled = pauseEnabled,
                        tint = p.textSecondary,
                    )
                    AutoIconButton(
                        iconRes = R.drawable.lucide_ic_ellipsis,
                        contentDescription = "更多任务操作",
                        onClick = { showMoreMenu = true },
                        enabled = !busy,
                        tint = p.textSecondary,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))

            val showRecords = base != null && detailTab == "records"
            if (showRecords) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when {
                        historyLoading && historyRecords == null -> {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                                Spacer(Modifier.height(12.dp))
                                Text("正在加载任务运行记录…", color = p.textTertiary, fontSize = 13.sp)
                            }
                        }
                        historyError != null -> {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text("无法加载任务运行记录", color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(6.dp))
                                Text(historyError ?: "", color = p.textTertiary, fontSize = 13.sp, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(16.dp))
                                MobButton("重试", onClick = { historyReload++ })
                            }
                        }
                        historyRecords != null && historyRecords!!.isEmpty() -> {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text("暂无任务运行记录", color = p.textTertiary, fontSize = 14.sp)
                            }
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 28.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                item(key = "records-head") {
                                    Text("已保存的任务运行记录", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                                }
                                itemsIndexed(historyRecords.orEmpty()) { _, record ->
                                    AutoHistoryCard(record = record, nowMillis = clockNow, onOpenSession = onOpenSession)
                                }
                                item(key = "records-refresh") {
                                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            Modifier.height(36.dp).clip(RoundedCornerShape(10.dp))
                                                .clickable(enabled = !historyLoading && !historyLoadingMore) { historyReload++ }
                                                .padding(horizontal = 14.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                if (historyLoading) "正在刷新…" else "刷新",
                                                color = if (historyLoading) p.textTertiary else p.accent,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                                if (historyNextBefore != null || historyMoreError != null) {
                                    item(key = "records-more") {
                                        Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            historyMoreError?.takeIf { it.isNotBlank() }?.let { message ->
                                                Text("加载更早记录失败：$message", color = p.error, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
                                                Spacer(Modifier.height(4.dp))
                                            }
                                            if (historyNextBefore != null) {
                                                Box(
                                                    Modifier.height(36.dp).clip(RoundedCornerShape(10.dp))
                                                        .clickable(enabled = !historyLoadingMore) { loadMoreHistory() }
                                                        .padding(horizontal = 14.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text(
                                                        text = when {
                                                            historyLoadingMore -> "正在加载更早记录…"
                                                            historyMoreError != null -> "重试加载更早记录"
                                                            else -> "加载更早记录"
                                                        },
                                                        color = if (historyLoadingMore) p.textTertiary else p.accent,
                                                        fontSize = 13.sp,
                                                        lineHeight = 18.sp,
                                                        fontWeight = FontWeight.Medium,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (historyPruned || historyUnavailable || historyRetention != null) {
                                    item(key = "records-foot") {
                                        Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                            if (historyPruned) Text("更早的运行记录已清理", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                                            if (historyUnavailable) Text("更早的运行记录不可用", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                                            historyRetention?.let { r ->
                                                Text("每个任务最多保留近 ${r.days} 天内的 ${r.records} 条运行记录。", color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)
                        .padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 28.dp),
                ) {
                    if (base != null) {
                        Text(
                            base?.title.orEmpty(),
                            color = p.textPrimary,
                            fontSize = 20.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.lucide_ic_clock), null, tint = p.textTertiary, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(detailNextRunLine(base!!, clockNow), color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp)
                        }
                        if (executionActive) {
                            Spacer(Modifier.height(10.dp))
                            AutoInlineNotice("此任务已排队或执行中，请在会话中管理任务", error = false)
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    AutoLabeledField("任务名称") {
                        AutoTextField(
                            value = draft.title,
                            onValueChange = {
                                if (!busy) {
                                    draft = draft.copy(title = it.take(120))
                                    clearError()
                                }
                            },
                            placeholder = "例如：每日阅读摘要",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    AutoLabeledField("任务内容") {
                        AutoTextField(
                            value = draft.prompt,
                            onValueChange = {
                                if (!busy) {
                                    draft = draft.copy(prompt = it)
                                    clearError()
                                }
                            },
                            placeholder = "说明任务内容和预期结果\n例如：汇总阅读清单中的新文章，并附原文链接",
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = false,
                            minLines = 4,
                            maxLines = 10,
                            minHeight = 120.dp,
                            enabled = !busy,
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                    AutoSelectorRow(
                        label = "执行位置",
                        value = targetOptionLabel(draft.targetKind),
                        onClick = { if (!busy) picker = AutoPicker.Target },
                        enabled = !busy,
                    )
                    Text(
                        targetOptionHelp(draft.targetKind),
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
                    )
                    if (draft.targetKind == "new_once" || draft.targetKind == "new") {
                        val limitText = when {
                            deliveryLimits != null -> "最小运行间隔：" + scheduleIntervalLabel(deliveryLimits!!.newSessionIntervalSeconds)
                            deliveryLimitsError != null -> deliveryLimitsError.orEmpty()
                            else -> "正在读取运行间隔限制…"
                        }
                        if (deliveryLimitsError != null && !deliveryLimitsLoading) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 2.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    limitText,
                                    color = p.error,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "重试",
                                    color = p.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !busy) { deliveryLimitsReload++ }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        } else {
                            Text(
                                limitText,
                                color = p.textTertiary,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(start = 2.dp, bottom = 8.dp),
                            )
                        }
                    }
                    if (draft.targetKind != "session") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 2.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "工作目录（可选）",
                                color = p.textSecondary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "选择目录",
                                color = p.accent,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !busy) { cwdPickerOpen = true }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                        AutoTextField(
                            value = draft.targetCwd,
                            onValueChange = { draft = draft.copy(targetCwd = it); clearError() },
                            placeholder = "/path/to/workspace（留空使用默认目录）",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                        )
                        Text(
                            "新会话创建时使用的工作目录；Host 会校验目录是否存在。",
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(start = 2.dp, top = 3.dp, bottom = 6.dp),
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(start = 2.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Agent 预设（可选）",
                                color = p.textSecondary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "选择预设",
                                color = p.accent,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !busy) { presetPickerOpen = true }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                        AutoTextField(
                            value = draft.targetAgentPreset,
                            onValueChange = { draft = draft.copy(targetAgentPreset = it); clearError() },
                            placeholder = "留空使用默认 Agent 预设",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                        )
                        Text(
                            "新会话使用的 Agent 预设 id；留空由 Host 使用默认预设。",
                            color = p.textTertiary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(start = 2.dp, top = 3.dp, bottom = 6.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    AutoSectionTitle("运行时间")
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                    AutoSelectorRow(
                        label = "重复",
                        value = autoRepeatLabel(draft),
                        onClick = { if (!busy) picker = AutoPicker.Repeat },
                        enabled = !busy,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                    when (draft.repeat) {
                        AutoRepeat.Once -> {
                            AutoSelectorRow(
                                label = "日期",
                                value = formatEditorDate(draft.date),
                                onClick = { if (!busy) picker = AutoPicker.Date },
                                enabled = !busy,
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                            AutoSelectorRow(
                                label = "时间",
                                value = draft.time,
                                onClick = { if (!busy) picker = AutoPicker.Time },
                                enabled = !busy,
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                            AutoSelectorRow(
                                label = "时区",
                                value = zoneDisplay(draft.timeZone),
                                onClick = { if (!busy) picker = AutoPicker.Zone },
                                enabled = !busy,
                            )
                        }
                        AutoRepeat.Minutely, AutoRepeat.Hourly -> {
                            AutoStepperRow(
                                label = "重复间隔",
                                value = draft.interval,
                                min = 1,
                                max = 9999,
                                suffix = if (draft.repeat == AutoRepeat.Minutely) "分钟" else "小时",
                                enabled = !busy,
                                onChange = {
                                    draft = draft.copy(interval = it)
                                    clearError()
                                },
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                        }
                        AutoRepeat.Daily -> {
                            AutoSelectorRow(
                                label = "时间",
                                value = draft.time,
                                onClick = { if (!busy) picker = AutoPicker.Time },
                                enabled = !busy,
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                            AutoSelectorRow(
                                label = "时区",
                                value = zoneDisplay(draft.timeZone),
                                onClick = { if (!busy) picker = AutoPicker.Zone },
                                enabled = !busy,
                            )
                        }
                        AutoRepeat.Weekly -> {
                            AutoSelectorRow(
                                label = "时间",
                                value = draft.time,
                                onClick = { if (!busy) picker = AutoPicker.Time },
                                enabled = !busy,
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                            AutoWeekdayRow(
                                selected = draft.weekdays,
                                enabled = !busy,
                                onToggle = { day ->
                                    draft = draft.copy(weekdays = if (day in draft.weekdays) draft.weekdays - day else draft.weekdays + day)
                                    clearError()
                                },
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                            AutoSelectorRow(
                                label = "时区",
                                value = zoneDisplay(draft.timeZone),
                                onClick = { if (!busy) picker = AutoPicker.Zone },
                                enabled = !busy,
                            )
                        }
                        AutoRepeat.Monthly -> {
                            AutoStepperRow(
                                label = "每月日期",
                                value = draft.monthDay.toString(),
                                min = 1,
                                max = 31,
                                suffix = "日",
                                enabled = !busy,
                                onChange = {
                                    val n = it.toIntOrNull() ?: 1
                                    draft = draft.copy(monthDay = n.coerceIn(1, 31))
                                    clearError()
                                },
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                            AutoSelectorRow(
                                label = "时间",
                                value = draft.time,
                                onClick = { if (!busy) picker = AutoPicker.Time },
                                enabled = !busy,
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                            AutoSelectorRow(
                                label = "时区",
                                value = zoneDisplay(draft.timeZone),
                                onClick = { if (!busy) picker = AutoPicker.Zone },
                                enabled = !busy,
                            )
                        }
                        AutoRepeat.Custom -> {
                            Spacer(Modifier.height(12.dp))
                            AutoLabeledField("自定义规则") {
                                AutoTextField(
                                    value = draft.customText,
                                    onValueChange = {
                                        if (!busy) {
                                            draft = draft.copy(customText = it)
                                            clearError()
                                        }
                                    },
                                    placeholder = "Cron：0 9 * * *\n或 RRULE：DTSTART;TZID=Asia/Shanghai:20261219T090000\nRRULE:FREQ=DAILY;INTERVAL=1",
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = false,
                                    minLines = 4,
                                    maxLines = 8,
                                    minHeight = 120.dp,
                                    enabled = !busy,
                                    textStyle = TextStyle(color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontFamily = DshCodeFontFamily),
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            val t = parseEditableTime(draft.time) ?: LocalTime.of(9, 0)
                            val hh = pad2(t.hour)
                            val mm = pad2(t.minute)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MobChip("每天 $hh:$mm", onClick = {
                                    draft = draft.copy(customText = "${t.minute} ${t.hour} * * *")
                                    clearError()
                                })
                                MobChip("工作日 $hh:$mm", onClick = {
                                    draft = draft.copy(customText = "${t.minute} ${t.hour} * * 1-5")
                                    clearError()
                                })
                                MobChip("每月 ${draft.monthDay} 日 $hh:$mm", onClick = {
                                    draft = draft.copy(customText = "${t.minute} ${t.hour} ${draft.monthDay} * *")
                                    clearError()
                                })
                                MobChip("RRULE 模板", onClick = {
                                    dailyRRuleTemplate(draft, System.currentTimeMillis())?.let { tpl ->
                                        draft = draft.copy(customText = tpl)
                                        clearError()
                                    }
                                })
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Cron 使用所选时区；RRULE 需以 DTSTART（含 TZID）与 RRULE 两行书写。",
                                color = p.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            AutoSelectorRow(
                                label = "时区",
                                value = zoneDisplay(draft.timeZone),
                                onClick = { if (!busy) picker = AutoPicker.Zone },
                                enabled = !busy,
                            )
                        }
                    }
                    if (base != null) {
                        Spacer(Modifier.height(20.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL3))
                        Spacer(Modifier.height(12.dp))
                        val link = base?.linkedSessionId
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("关联会话", color = p.textPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                                Spacer(Modifier.height(2.dp))
                                val help = when {
                                    base?.targetKind == "session" -> link ?: "当前关联会话不可用"
                                    base?.targetKind == "new" -> if (link != null) "最近运行会话：${shortId(link)}" else "每次运行创建新会话"
                                    else -> if (link != null) "最近运行会话：${shortId(link)}" else "首次运行后创建"
                                }
                                Text(help, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (link != null) {
                                Spacer(Modifier.width(8.dp))
                                MobButton("打开会话", onClick = { onOpenSession(link) }, primary = false, iconRes = R.drawable.lucide_ic_arrow_up_right)
                            }
                        }
                    }
                }
            }

            val showSaveFooter = !showRecords || dirty
            if (showSaveFooter) {
                if (formError != null) {
                    AutoInlineNotice(
                        text = formError ?: "",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        actionText = when {
                            conflict -> "刷新最新"
                            missing -> "返回列表"
                            else -> null
                        },
                        onAction = when {
                            conflict -> ({ reloadLatest() })
                            missing -> ({ focusManager.clearFocus(); onBack() })
                            else -> null
                        },
                    )
                } else if (remoteChanged) {
                    AutoInlineNotice(
                        text = "任务已在其他端更新；你的修改尚未保存。",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        actionText = "刷新最新",
                        onAction = { reloadLatest() },
                    )
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (dirty) "有未保存的修改" else "",
                        color = p.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MobButton(
                        text = if (isNew) "取消" else "放弃",
                        onClick = {
                            if (busy) return@MobButton
                            focusManager.clearFocus()
                            if (isNew) {
                                onBack()
                            } else {
                                base?.let { draft = draftFromEntry(it) }
                                clearError()
                            }
                        },
                        primary = false,
                        enabled = !busy && (isNew || dirty),
                    )
                    Spacer(Modifier.width(8.dp))
                    MobButton(
                        text = when {
                            busy && isNew -> "创建中…"
                            busy -> "保存中…"
                            isNew -> "创建任务"
                            else -> "保存修改"
                        },
                        onClick = { save() },
                        primary = true,
                        enabled = saveEnabled,
                    )
                }
            }
        }

        if (showMoreMenu) {
            Box(
                modifier = Modifier.fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = { showMoreMenu = false }),
            ) {
                Column(
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 52.dp, end = 12.dp)
                        .widthIn(min = 220.dp, max = 300.dp).clip(RoundedCornerShape(16.dp))
                        .background(p.menuSurface).border(1.dp, p.borderL2, RoundedCornerShape(16.dp))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {}),
                ) {
                    AutoMenuItem(
                        iconRes = R.drawable.lucide_ic_play,
                        title = "立即运行",
                        subtitle = runHint,
                        enabled = !runHeld,
                        onClick = { runNow() },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
                    AutoMenuItem(
                        iconRes = R.drawable.lucide_ic_trash,
                        title = "删除任务",
                        subtitle = "删除任务及其运行记录",
                        enabled = !deleteHeld,
                        danger = true,
                        onClick = {
                            showMoreMenu = false
                            showDeleteConfirm = true
                        },
                    )
                }
            }
        }

        picker?.let { current ->
            when (current) {
                AutoPicker.Repeat -> AutoRepeatPickerDialog(
                    current = draft.repeat,
                    onPick = { rep ->
                        val text = if (rep == AutoRepeat.Custom && draft.customText.isBlank()) defaultCronTemplate(draft) else draft.customText
                        draft = draft.copy(repeat = rep, customText = text)
                        clearError()
                        picker = null
                    },
                    onDismiss = { picker = null },
                )
                AutoPicker.Target -> AutoTargetPickerDialog(
                    current = draft.targetKind,
                    hasLinkedSession = base?.targetSessionId?.isNotBlank() == true,
                    onPick = { kind ->
                        draft = draft.copy(
                            targetKind = kind,
                            targetSessionId = if (kind == "session") (base?.targetSessionId ?: draft.targetSessionId) else "",
                        )
                        clearError()
                        picker = null
                    },
                    onDismiss = { picker = null },
                )
                AutoPicker.Zone -> AutoZonePickerDialog(
                    current = draft.timeZone,
                    onPick = { zone ->
                        draft = draft.copy(timeZone = zone)
                        clearError()
                        picker = null
                    },
                    onDismiss = { picker = null },
                )
                AutoPicker.Date -> AutoDatePickerDialog(
                    initial = draft.date,
                    onPick = { date ->
                        draft = draft.copy(date = date)
                        clearError()
                        picker = null
                    },
                    onDismiss = { picker = null },
                )
                AutoPicker.Time -> AutoTimePickerDialog(
                    initial = draft.time,
                    onPick = { time ->
                        draft = draft.copy(time = time)
                        clearError()
                        picker = null
                    },
                    onDismiss = { picker = null },
                )
            }
        }
    }

    HostDirectoryPickerDialog(
        visible = cwdPickerOpen,
        activity = activity,
        initialPath = draft.targetCwd,
        onDismiss = { cwdPickerOpen = false },
        onPick = { path ->
            draft = draft.copy(targetCwd = path)
            clearError()
            cwdPickerOpen = false
        },
    )
    AgentPresetPickerDialog(
        visible = presetPickerOpen,
        activity = activity,
        selectedId = draft.targetAgentPreset.trim(),
        onDismiss = { presetPickerOpen = false },
        onPick = { presetId ->
            draft = draft.copy(targetAgentPreset = presetId)
            clearError()
            presetPickerOpen = false
        },
    )
    if (showDeleteConfirm && base != null) {
        val task = base!!
        MobConfirmDialog(
            title = "删除此任务？",
            body = "任务将停止触发，并连同其已保存的任务运行记录一并删除。原会话及其消息仍然保留；已排队的消息不会被撤回。",
            confirmText = if (busy) "正在删除…" else "确认删除",
            onConfirm = { if (!busy) performDelete() },
            onDismiss = { if (!busy) showDeleteConfirm = false },
            danger = true,
            extra = {
                Text(
                    task.prompt,
                    color = p.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.selector).padding(12.dp),
                )
            },
        )
    }
}

@Composable
private fun AutoHistoryCard(record: NativeScheduleHistoryRecord, nowMillis: Long, onOpenSession: (String) -> Unit) {
    val p = LocalDshPalette.current
    val context = LocalContext.current
    var promptCopied by remember(record) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.layer2)
            .border(1.dp, p.borderL2, RoundedCornerShape(16.dp)).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.lucide_ic_clock), null, tint = p.textTertiary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                "已送达 ${formatScheduleAbsolute(record.deliveredAt, nowMillis)}",
                color = p.textPrimary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "计划时间：${formatScheduleAbsolute(record.scheduledAt, nowMillis)}",
            color = p.textTertiary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        if (!record.prompt.isNullOrBlank()) {
            var promptExpanded by remember(record) { mutableStateOf(false) }
            val canExpand = scheduleHistoryPromptCanExpand(record.prompt)
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Text(
                    record.prompt,
                    color = p.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    maxLines = if (promptExpanded) Int.MAX_VALUE else 3,
                    overflow = if (promptExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canExpand) {
                    Text(
                        if (promptExpanded) "收起" else "展开",
                        color = p.accent,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp))
                            .clickable { promptExpanded = !promptExpanded }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                Text(
                    if (promptCopied) "已复制" else "复制提示词",
                    color = p.accent,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp))
                        .clickable {
                            val copied = runCatching {
                                val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                manager.setPrimaryClip(ClipData.newPlainText("自动化任务提示词", record.prompt))
                            }.isSuccess
                            if (copied) promptCopied = true
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "送达会话：${shortId(record.targetSessionId)}",
                color = p.textTertiary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (record.targetSessionId.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                MobChip(
                    text = "打开会话",
                    onClick = { onOpenSession(record.targetSessionId) },
                    trailingChevron = true,
                )
            }
        }
    }
}

@Composable
private fun AutoStepperRow(
    label: String,
    value: String,
    min: Int,
    max: Int,
    suffix: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    val p = LocalDshPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, maxLines = 1, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled) {
                        val n = value.toIntOrNull() ?: min
                        onChange((n - 1).coerceAtLeast(min).toString())
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("−", color = if (enabled) p.textPrimary else p.textTertiary, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            }
            AutoTextField(
                value = value,
                onValueChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(6)
                    onChange(digits)
                },
                placeholder = "",
                modifier = Modifier.width(64.dp),
                enabled = enabled,
                centerText = true,
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            )
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled) {
                        val n = value.toIntOrNull() ?: min
                        onChange((n + 1).coerceAtMost(max).toString())
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("+", color = if (enabled) p.textPrimary else p.textTertiary, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            }
            if (suffix.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(suffix, color = p.textTertiary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun AutoWeekdayRow(selected: Set<Int>, enabled: Boolean, onToggle: (Int) -> Unit) {
    val p = LocalDshPalette.current
    val names = listOf("一", "二", "三", "四", "五", "六", "日")
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("星期", color = p.textPrimary, fontSize = 14.sp, lineHeight = 22.sp, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (day in 1..7) {
                val isSelected = day in selected
                Box(
                    modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled) { onToggle(day) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) p.primaryButton else p.selector),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            names[day - 1],
                            color = if (isSelected) p.primaryButtonText else p.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoRepeatPickerDialog(current: AutoRepeat, onPick: (AutoRepeat) -> Unit, onDismiss: () -> Unit) {
    AutoDialog(title = "重复方式", onDismiss = onDismiss) {
        val options = listOf(
            AutoRepeat.Once to ("仅一次" to "在指定日期和时间运行一次"),
            AutoRepeat.Minutely to ("每 N 分钟" to "固定间隔重复，最小 1 分钟"),
            AutoRepeat.Hourly to ("每 N 小时" to "固定间隔重复，最小 1 小时"),
            AutoRepeat.Daily to ("每天" to "每天在指定时间运行"),
            AutoRepeat.Weekly to ("每周" to "每周在所选星期与时间运行"),
            AutoRepeat.Monthly to ("每月" to "每月在指定日期与时间运行，不足该日则月末"),
            AutoRepeat.Custom to ("自定义 RRULE / Cron" to "使用 Cron 表达式或 DTSTART/RRULE 规则"),
        )
        Column(Modifier.fillMaxWidth()) {
            options.forEach { (value, pair) ->
                AutoMenuItem(
                    iconRes = 0,
                    title = pair.first,
                    subtitle = pair.second,
                    selected = value == current,
                    onClick = { onPick(value) },
                )
            }
        }
    }
}

@Composable
private fun AutoTargetPickerDialog(current: String, hasLinkedSession: Boolean, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AutoDialog(title = "执行位置", onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            if (hasLinkedSession) {
                AutoMenuItem(
                    iconRes = R.drawable.lucide_ic_message_circle,
                    title = targetOptionLabel("session"),
                    subtitle = targetOptionHelp("session"),
                    selected = current == "session",
                    onClick = { onPick("session") },
                )
            }
            AutoMenuItem(
                iconRes = R.drawable.lucide_ic_plus_circle,
                title = targetOptionLabel("new_once"),
                subtitle = targetOptionHelp("new_once"),
                selected = current == "new_once",
                onClick = { onPick("new_once") },
            )
            AutoMenuItem(
                iconRes = R.drawable.lucide_ic_file_plus,
                title = targetOptionLabel("new"),
                subtitle = targetOptionHelp("new"),
                selected = current == "new",
                onClick = { onPick("new") },
            )
        }
    }
}

@Composable
private fun AutoZonePickerDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val system = ZoneId.systemDefault().id
    val zones = remember(current) { autoZoneChoices(current, system) }
    AutoDialog(title = "选择时区", onDismiss = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
            items(zones, key = { it }) { zone ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .clickable { onPick(zone) }.padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            zoneDisplay(zone) + if (zone == system) "（系统）" else "",
                            color = p.textPrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = if (zone == current) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (zone == current) {
                        Spacer(Modifier.width(8.dp))
                        Icon(painterResource(R.drawable.lucide_ic_check), contentDescription = "当前时区", tint = p.accent, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            MobButton("取消", primary = false, onClick = onDismiss)
        }
    }
}

@Composable
private fun AutoDatePickerDialog(initial: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val initialDate = parseEditableDate(initial) ?: LocalDate.now()
    var shownMonth by remember(initial) { mutableStateOf(YearMonth.from(initialDate)) }
    val today = LocalDate.now()
    AutoDialog(title = "选择日期", onDismiss = onDismiss) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AutoIconButton(R.drawable.lucide_ic_chevron_left, "上个月", { shownMonth = shownMonth.minusMonths(1) })
            Text(
                "${shownMonth.year}年${shownMonth.monthValue}月",
                color = p.textPrimary,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            AutoIconButton(R.drawable.lucide_ic_chevron_right, "下个月", { shownMonth = shownMonth.plusMonths(1) })
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { dayName ->
                Text(dayName, color = p.textTertiary, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        val offset = shownMonth.atDay(1).dayOfWeek.value - 1
        val length = shownMonth.lengthOfMonth()
        val cells = ((offset + length + 6) / 7) * 7
        var rowStart = 0
        while (rowStart < cells) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val day = rowStart + col - offset + 1
                    if (day in 1..length) {
                        val date = shownMonth.atDay(day)
                        val selected = date == initialDate
                        val isToday = date == today
                        Box(
                            modifier = Modifier.weight(1f).height(44.dp)
                                .clickable { onPick(date.toString()); onDismiss() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(18.dp))
                                    .background(if (selected) p.primaryButton else Color.Transparent)
                                    .then(if (isToday && !selected) Modifier.border(1.dp, p.borderL3, RoundedCornerShape(18.dp)) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "$day",
                                    color = if (selected) p.primaryButtonText else if (isToday) p.accent else p.textPrimary,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontWeight = if (selected || isToday) FontWeight.Medium else FontWeight.Normal,
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f).height(44.dp))
                    }
                }
            }
            rowStart += 7
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            MobButton("今天", primary = false, onClick = {
                val d = LocalDate.now()
                onPick(d.toString())
                onDismiss()
            })
            Spacer(Modifier.width(8.dp))
            MobButton("取消", primary = false, onClick = onDismiss)
        }
    }
}

@Composable
private fun AutoTimeUnit(value: String, minusLabel: String, plusLabel: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    val p = LocalDshPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onMinus),
            contentAlignment = Alignment.Center,
        ) {
            Text("−", color = p.textPrimary, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { contentDescription = minusLabel })
        }
        Box(
            modifier = Modifier.width(52.dp).height(44.dp).clip(RoundedCornerShape(12.dp)).background(p.selector),
            contentAlignment = Alignment.Center,
        ) {
            Text(value, color = p.textPrimary, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
        }
        Box(
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onPlus),
            contentAlignment = Alignment.Center,
        ) {
            Text("+", color = p.textPrimary, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { contentDescription = plusLabel })
        }
    }
}

@Composable
private fun AutoTimePickerDialog(initial: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val parsed = parseEditableTime(initial) ?: LocalTime.of(9, 0)
    var hour by remember(initial) { mutableIntStateOf(parsed.hour) }
    var minute by remember(initial) { mutableIntStateOf(parsed.minute) }
    AutoDialog(title = "选择时间", onDismiss = onDismiss) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            AutoTimeUnit(
                value = pad2(hour),
                minusLabel = "减小小时",
                plusLabel = "增大小时",
                onMinus = { hour = (hour + 23) % 24 },
                onPlus = { hour = (hour + 1) % 24 },
            )
            Text(":", color = p.textPrimary, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 4.dp))
            AutoTimeUnit(
                value = pad2(minute),
                minusLabel = "减小分钟",
                plusLabel = "增大分钟",
                onMinus = { minute = (minute + 59) % 60 },
                onPlus = { minute = (minute + 1) % 60 },
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("09:00", "12:00", "18:00", "21:00").forEach { preset ->
                val h = preset.substring(0, 2).toIntOrNull() ?: 9
                val m = preset.substring(3, 5).toIntOrNull() ?: 0
                MobChip(
                    text = preset,
                    onClick = { hour = h; minute = m },
                    selected = hour == h && minute == m,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            MobButton("取消", primary = false, onClick = onDismiss)
            Spacer(Modifier.width(8.dp))
            MobButton("确定", onClick = {
                onPick("${pad2(hour)}:${pad2(minute)}")
                onDismiss()
            })
        }
    }
}
