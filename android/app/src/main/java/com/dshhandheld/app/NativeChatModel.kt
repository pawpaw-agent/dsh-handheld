package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

// 会话页（对话）的纯数据模型与事件解析：把 session/follow 的 snapshot 记录、
// 实时事件与 projections 折叠成可直接渲染的行、Turn 汇总、统计和 slash 指令卡片。
// 与手机 web 对齐（顺序：用户气泡 → Turn 头 → 上下文/思考/工具 → 助手回答 → 操作行）。

internal enum class ChatRowKind { TurnHeader, User, Context, Reasoning, Tool, Assistant, Deliverables, Changes, Command }

internal data class ChatSubCall(
    val callId: String,
    val parentCallId: String = "",
    val name: String,
    val argsJson: String = "",
    val result: String = "",
    val images: List<NativeImageRef> = emptyList(),
    val isError: Boolean = false,
    val done: Boolean = false,
)

internal data class ChatRow(
    val key: String,
    val seq: Long,
    val kind: ChatRowKind,
    val time: Long = 0L,
    val turn: Int = 0,
    val step: Int = 0,
    // 用户 / 助手文本与图片、用户消息携带的文件附件
    val text: String = "",
    val images: List<NativeImageRef> = emptyList(),
    val files: List<NativeFileAttachment> = emptyList(),
    val deliverables: List<NativeDeliverable> = emptyList(),
    // 本轮改动卡片：workspace/changes 事件序号（Host 按它提供 summary/diff）
    val changesSeq: Long = 0L,
    // Turn 头（已完成 / 已停止 / 处理失败；运行中不渲染）
    val turnClosed: Boolean = false,
    // turn/end 事件 seq：按 Turn 分支时作为 session/fork 的 atSeq
    val turnEndSeq: Long = 0L,
    val turnStartTime: Long = 0L,
    val turnEndTime: Long = 0L,
    val turnReason: String = "",
    // 工具根调用（run_code / bash / read 等）与 PTC 子调用
    val toolName: String = "",
    val toolArgs: String = "",
    val toolCallId: String = "",
    val toolTitle: String = "",
    val toolSummary: String = "",
    val toolResult: String = "",
    val toolMeta: String = "",
    val todoBaseline: List<TodoToolItem>? = null,
    val toolImages: List<NativeImageRef> = emptyList(),
    val toolError: Boolean = false,
    val toolErrorCode: String = "",
    val toolErrorName: String = "",
    val toolErrorReason: String = "",
    val toolDone: Boolean = false,
    val subCalls: List<ChatSubCall> = emptyList(),
    // 上下文注入（用户角色、非 user source；默认折叠）
    val contextSource: String = "",
    val contextSummary: String = "",
    val contextBody: String = "",
    // 助手消息尾部的用量（Turn 尾操作行显示「用量 N tok」）
    val usageTotal: Long? = null,
    val usageOutput: Long? = null,
    val usageInput: Long? = null,
    val usageCacheRead: Long? = null,
    val usageCacheWrite: Long? = null,
    val usageReasoning: Long? = null,
    val usageRoute: String = "",
    // 持久用户消息 id（用于对账 inbox next-step 待插话消息，避免 durable 到达后重复显示）
    val messageId: String = "",
    // slash 指令生命周期（command/run ↔ command/done 按 commandId 配对）
    val commandId: String = "",
    val commandName: String = "",
    val commandArgs: String = "",
    val commandDone: Boolean = false,
    val commandOk: Boolean = true,
    val commandText: String = "",
)

internal data class ChatStats(
    val turns: Int = 0,
    val steps: Int = 0,
    val decodeTokens: Long = 0L,
    val decodeMs: Long = 0L,
    val uncachedInputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val cacheWriteTokens: Long = 0L,
    val pressureTokens: Long = 0L,
    val contextWindow: Long = 0L,
) {
    val totalTokens: Long get() = uncachedInputTokens + outputTokens + cacheReadTokens + cacheWriteTokens
    val hasContent: Boolean get() = turns > 0 || steps > 0 || totalTokens > 0L
    val tokensPerSecond: String? get() = if (decodeMs > 0L && decodeTokens > 0L) formatTokensPerSecond(decodeTokens * 1000.0 / decodeMs.toDouble()) else null
    val totalLabel: String get() = formatTokenCount(totalTokens)
    val cacheHitPercent: Int?
        get() {
            val prompt = uncachedInputTokens + cacheReadTokens + cacheWriteTokens
            if (prompt <= 0L) return null
            return ((cacheReadTokens * 100.0) / prompt.toDouble()).roundToInt().coerceIn(0, 100)
        }
    val contextPercent: Int?
        get() {
            if (contextWindow <= 0L) return null
            return ((pressureTokens * 100.0) / contextWindow.toDouble()).roundToInt().coerceIn(0, 100)
        }
}

/** 排队消息 / 待插话消息里的一段附件（用于队列条与待插话气泡预览）。 */
internal data class QueuedAttachment(val kind: String, val name: String, val bytes: Long = -1L)

/** inbox 里一条待处理用户输入（next-turn = 排队；next-step = 已插话待下一步消费）。 */
internal data class QueuedInput(
    val id: String,
    val text: String,
    val editable: Boolean,
    val images: List<NativeImageRef> = emptyList(),
    val files: List<NativeFileAttachment> = emptyList(),
    val attachments: List<QueuedAttachment> = emptyList(),
    val sourceKind: String = "",
    val sourceRpcId: String = "",
) {
    /** 队列条预览：优先文本，否则列出附件（与 web queue dock 的 preview 对应）。 */
    val preview: String
        get() = text.ifBlank {
            attachments.joinToString(" · ") { it.name.ifBlank { if (it.kind == "image") "图片" else "文件" } }
                .ifBlank { "（空消息）" }
        }
}

/** 一个正在流式生成中的内容块（文本/思考/工具调用参数），按 Host stream chunk index 排序。 */
internal data class ChatStreamingBlock(
    val kind: String,
    /** Host StreamChunk content block index；作为 transient 行稳定 key，避免其他块出现/过滤导致整行重建。 */
    val index: Int = 0,
    val text: String = "",
    val toolCallId: String = "",
    val toolName: String = "",
    val toolArgs: String = "",
)

/** 当前 live assistant attempt 的流式快照；settled=true 表示已收到 end(committed assistant/message)、等待 durable 消息落库。 */
internal data class ChatStreamingState(
    val attemptId: String = "",
    val turn: Int = 0,
    val step: Int = 0,
    val blocks: List<ChatStreamingBlock> = emptyList(),
    val settled: Boolean = false,
)

internal data class ChatState(
    val rows: List<ChatRow> = emptyList(),
    val stats: ChatStats = ChatStats(),
    val runningTurnStart: Long = 0L,
    val lastPromptAt: Long = 0L,
    val modelProvider: String = "",
    val modelId: String = "",
    val modelEffort: String = "",
    val backgroundJobs: Int = 0,
    /** inbox next-turn：排队等下一轮发送的消息（queue dock）。 */
    val queuedInputs: List<QueuedInput> = emptyList(),
    /** inbox next-step：运行中已插话、等待下一步消费的用户消息（以 pending 气泡显示）。 */
    val pendingSteering: List<QueuedInput> = emptyList(),
    /** 正在流式生成的 assistant/reasoning/tool-call（尚未落到 durable 行）。 */
    val streaming: ChatStreamingState? = null,
    /** plan 投影：计划模式当前是否激活 / 是否有切换命令等待生效。 */
    val planModeActive: Boolean = false,
    val planModePending: Boolean = false,
    /** userQuestions 投影：可回答（active）与已结算（settled）的问题调用；available=false 表示旧快照无此投影。 */
    val userQuestions: UserQuestionsProjection = UserQuestionsProjection(),
)

/** 把 inbox 里一条 wire UserMessage 解析成队列/待插话 UI 模型。 */
internal fun parseQueuedInput(message: JSONObject): QueuedInput? {
    val id = message.optString("id")
    if (id.isBlank()) return null
    val content = message.optJSONArray("content") ?: JSONArray()
    val parsed = parseContent(message)
    var allText = content.length() > 0
    val attachments = ArrayList<QueuedAttachment>()
    for (i in 0 until content.length()) {
        val block = content.optJSONObject(i) ?: continue
        val type = jsonText(block, "type")
        if (type != "text") allText = false
        if (type == "image" || type == "file") {
            val attachment = block.optJSONObject("attachment")
            if (attachment != null) {
                attachments += QueuedAttachment(
                    kind = type,
                    name = jsonText(attachment, "name"),
                    bytes = attachment.optLong("bytes", -1L),
                )
            }
        }
    }
    val source = message.optJSONObject("source")
    return QueuedInput(
        id = id,
        text = parsed.text,
        editable = allText,
        images = parsed.images,
        files = parsed.files,
        attachments = attachments,
        sourceKind = jsonText(source, "kind"),
        sourceRpcId = jsonText(source, "rpcId"),
    )
}

/** 把直播中的 assistant 块映射为可复用现有行渲染器的 transient ChatRow（不进入 durable rows）。 */
internal fun streamingChatRows(streaming: ChatStreamingState?): List<ChatRow> {
    if (streaming == null) return emptyList()
    val out = ArrayList<ChatRow>()
    streaming.blocks.forEach { block ->
        when (block.kind) {
            "reasoning" -> if (block.text.isNotBlank()) {
                out += ChatRow(
                    key = "stream:" + streaming.attemptId + ":r:" + block.index,
                    seq = 0L,
                    kind = ChatRowKind.Reasoning,
                    turn = streaming.turn,
                    step = streaming.step,
                    text = block.text,
                )
            }
            "text" -> if (block.text.isNotBlank()) {
                out += ChatRow(
                    key = "stream:" + streaming.attemptId + ":a:" + block.index,
                    seq = 0L,
                    kind = ChatRowKind.Assistant,
                    turn = streaming.turn,
                    step = streaming.step,
                    text = block.text,
                )
            }
            "tool" -> if (block.toolName.isNotBlank() || block.toolArgs.isNotBlank()) {
                val subCalls = emptyList<ChatSubCall>()
                out += ChatRow(
                    key = "stream:" + streaming.attemptId + ":t:" + block.index,
                    seq = 0L,
                    kind = ChatRowKind.Tool,
                    turn = streaming.turn,
                    step = streaming.step,
                    toolName = block.toolName,
                    toolArgs = block.toolArgs,
                    toolCallId = block.toolCallId,
                    toolDone = false,
                    toolTitle = chatToolTitle(block.toolName, block.toolArgs, subCalls),
                    toolSummary = chatToolSummary(block.toolName, block.toolArgs, subCalls),
                )
            }
        }
    }
    return out
}

/** ui-conversation.busyEnter 只认 steer，其余（缺失/未知）按 queue。 */
internal fun normalizeBusyEnter(raw: String?): String = if (raw?.trim() == "steer") "steer" else "queue"

/** 与 web resolveSubmitMode 的 enter 手势一致：仅运行中且偏好 steer 时走插话；空闲/关闭窗口回退 queue。 */
internal fun resolvePromptMode(running: Boolean, busyEnter: String?): String =
    if (running && normalizeBusyEnter(busyEnter) == "steer") "steer" else "queue"

internal fun formatRunDuration(ms: Long): String {
    val total = max(0L, ms / 1000L)
    val hours = total / 3600L
    val minutes = (total / 60L) % 60L
    val seconds = total % 60L
    val parts = ArrayList<String>(3)
    if (hours > 0L) parts += "${hours}小时"
    if (total >= 60L) parts += "${minutes}分"
    parts += "${seconds}秒"
    return parts.joinToString("")
}

/** 精确 token：每三位加逗号（与 web formatExactTokens 一致；负数按 0）。 */
internal fun formatExactTokenCount(value: Long): String {
    val digits = value.coerceAtLeast(0L).toString()
    if (digits.length <= 3) return digits
    val out = StringBuilder(digits.length + digits.length / 3)
    val first = digits.length % 3
    if (first > 0) out.append(digits, 0, first)
    var i = first
    while (i < digits.length) {
        if (out.isNotEmpty()) out.append(',')
        out.append(digits, i, i + 3)
        i += 3
    }
    return out.toString()
}

/** 缓存命中率（1 位小数，近似 web formatCacheHitPercent）；promptTokens<=0 或 cacheRead 非法时返回 null。 */
internal fun formatCacheHitPercent(cacheReadTokens: Long, promptTokens: Long): String? {
    if (cacheReadTokens < 0L || promptTokens <= 0L) return null
    val pct = cacheReadTokens.coerceAtMost(promptTokens) * 100.0 / promptTokens
    return String.format(Locale.US, "%.1f%%", pct)
}

/** 紧凑 token：517 / 12.2K / 121K / 1.2M（与 web token-format 一致）。 */
internal fun formatTokenCount(value: Long): String {
    if (value < 1000L) return value.toString()
    if (value < 1_000_000L) return formatScaledToken(value / 1000.0) + "K"
    return formatScaledToken(value / 1_000_000.0) + "M"
}

private fun formatScaledToken(value: Double): String {
    if (value >= 100.0) return value.roundToInt().toString()
    val oneDecimal = String.format(Locale.US, "%.1f", value)
    return oneDecimal.trimEnd('0').trimEnd('.')
}

internal fun formatTokensPerSecond(tps: Double): String {
    val clamped = max(0.0, tps)
    return if (clamped >= 10.0) clamped.roundToInt().toString() else {
        val one = String.format(Locale.US, "%.1f", clamped)
        one.trimEnd('0').trimEnd('.')
    }
}

/** 消息操作行时间：当天 HH:mm；同年 M月d日 HH:mm；跨年再加年份。 */
internal fun formatMessageClock(time: Long, now: Long = System.currentTimeMillis()): String {
    if (time <= 0L) return ""
    val zone = ZoneId.systemDefault()
    val d = Instant.ofEpochMilli(time).atZone(zone)
    val n = Instant.ofEpochMilli(now).atZone(zone)
    val clock = String.format(Locale.US, "%02d:%02d", d.hour, d.minute)
    if (d.year == n.year && d.monthValue == n.monthValue && d.dayOfMonth == n.dayOfMonth) return clock
    val md = "${d.monthValue}月${d.dayOfMonth}日"
    return if (d.year == n.year) "$md $clock" else "${d.year}年$md $clock"
}

/** Turn 头文案：已完成 + 用时 / 已停止 / 处理失败；起点缺失时仅「已完成」。 */
internal fun turnHeaderLabel(row: ChatRow): String {
    if (!row.turnClosed) return ""
    val reason = row.turnReason
    if (reason == "aborted" || reason == "interrupted") return "已停止"
    if (reason == "error") return "处理失败"
    return if (row.turnStartTime > 0L && row.turnEndTime >= row.turnStartTime) {
        "已完成，用时 " + formatRunDuration(max(1000L, row.turnEndTime - row.turnStartTime))
    } else {
        "已完成"
    }
}

/** 上下文行折叠摘要：source kind（time-context / runtime-context / skill-catalog…）。 */
internal fun contextProducerLabel(sourceKind: String): String = when {
    sourceKind.isBlank() -> "context"
    sourceKind == "runtime-context" -> "runtime-context"
    else -> sourceKind
}

internal fun toolArgsObject(argsJson: String): JSONObject? = runCatching { JSONObject(argsJson) }.getOrNull()

internal fun toolFirstLine(text: String, limit: Int = 120): String =
    text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(limit).orEmpty()

internal enum class ToolRowVariant { Code, Read, Search, Bash, Write, Edit, Others }

/** 对齐 web tool-call-model 的行分类（决定标题、摘要、路径链接与图标）。 */
internal fun toolRowVariant(toolName: String): ToolRowVariant = when (toolName) {
    "bash", "pwsh" -> ToolRowVariant.Bash
    "read", "read_image", "web_fetch", "cordis_package_inspect", "cordis_runtime_inspect" -> ToolRowVariant.Read
    "web_search", "grep", "glob", "lsp" -> ToolRowVariant.Search
    "run_code", "cua_run_code" -> ToolRowVariant.Code
    "write" -> ToolRowVariant.Write
    "edit", "apply_patch" -> ToolRowVariant.Edit
    else -> ToolRowVariant.Others
}

/** 程序调用（run_code/cua_run_code 或带子调用）走 ProgramCallRow 规则，其余走直接工具行。 */
internal fun isToolProgramCall(toolName: String, subCalls: List<ChatSubCall>): Boolean =
    toolName == "run_code" || toolName == "cua_run_code" || subCalls.isNotEmpty()

/** web tool.title.*：直接工具行的标题（子调用也用它，而不是活动名）。 */
internal fun toolTitleLabel(toolName: String): String = when (toolName) {
    "read" -> "读取"
    "read_image" -> "读取图片"
    "web_fetch" -> "网页获取"
    "web_search" -> "网页搜索"
    "grep" -> "搜索文件内容"
    "glob" -> "查找文件"
    "bash", "pwsh" -> "运行命令"
    "write" -> "写入"
    "edit", "apply_patch" -> "编辑"
    "run_code", "cua_run_code" -> "源代码"
    "todo_write" -> "更新任务清单"
    "exit_plan_mode" -> "提交计划"
    "skill" -> "加载技能"
    "ask_user_question" -> "提问"
    "create_goal" -> "创建目标"
    "get_goal" -> "查看目标"
    "update_goal" -> "更新目标"
    "schedule_create" -> "创建自动化任务"
    "schedule_list" -> "查看自动化任务"
    "schedule_view" -> "查看自动化任务详情"
    "schedule_edit" -> "编辑自动化任务"
    "schedule_delete" -> "删除自动化任务"
    "schedule_update" -> "修改自动化任务"
    "job_list" -> "查看后台任务"
    "job_output" -> "读取任务输出"
    "job_kill" -> "取消后台任务"
    "subagent" -> "创建子智能体"
    "subagent_fork" -> "派生子智能体"
    "list_agents" -> "查看子智能体"
    "send_message", "session_send_message" -> "发送消息"
    "interrupt_agent" -> "中断智能体"
    "wait_agent" -> "等待消息…"
    "list_subagent_models" -> "查看可用模型"
    "spawn_teammate" -> "创建队友"
    "team_task_create" -> "创建团队任务"
    "team_task_get" -> "读取团队任务"
    "team_task_update" -> "更新团队任务"
    "team_task_list" -> "查看团队任务"
    "session_event_read" -> "读取事件"
    "session_event_search" -> "搜索事件"
    "session_event_trace" -> "追踪事件"
    "session_search" -> "搜索会话"
    "session_trace" -> "追踪会话"
    "terminal_open" -> "创建终端"
    "terminal_read" -> "读取终端"
    "terminal_list" -> "查看终端"
    "terminal_signal" -> "发送终端信号"
    "terminal_close" -> "关闭终端"
    "lsp" -> "查询代码符号"
    "workflow" -> "运行工作流"
    "ralph" -> "运行循环工作流"
    "cordis_package_inspect", "cordis_runtime_inspect", "cordis_inspect" -> "查询 Cordis 环境"
    "cordis_run" -> "运行 Cordis 插件"
    "cordis_stop" -> "停止 Cordis 插件"
    "cordis_undefine" -> "移除 Cordis 插件"
    "cordis_inspect_list" -> "检查提供方"
    "cordis_inspect_query" -> "查询运行时"
    "cordis_inspect_self" -> "检查动态插件"
    else -> "工具调用"
}

/** web tool.activity.* 分类键：程序头按全部子调用共享的活动取名。 */
internal fun toolActivityKey(toolName: String): String? = when (toolName) {
    "read", "read_image" -> "read"
    "grep", "glob", "lsp" -> "search"
    "write", "edit", "apply_patch", "str_replace_editor", "document_render", "document_convert", "document_recalculate", "office_render", "office_convert", "office_recalculate" -> "edit"
    "bash", "pwsh", "exec_command", "write_stdin", "terminal_open", "terminal_read", "terminal_send", "terminal_list", "terminal_signal", "terminal_close", "user_terminal_list", "user_terminal_read", "run_code", "cua_run_code" -> "commands"
    "web_search", "web_fetch" -> "web"
    "subagent", "list_subagent_models", "list_agents", "send_message", "session_send_message", "interrupt_agent", "wait_agent", "spawn_teammate" -> "agents"
    "todo_write", "create_goal", "get_goal", "update_goal", "exit_plan_mode", "team_task_create", "team_task_get", "team_task_update", "team_task_list", "timeline_pull", "timeline_read", "timeline_reply", "timeline_tasks", "timeline_tree" -> "plan"
    "ask_user_question", "request_user_input" -> "questions"
    "schedule_create", "schedule_list", "schedule_view", "schedule_edit", "schedule_delete", "schedule_update", "job_list", "job_output", "job_kill" -> "tasks"
    "session_event_read", "session_event_search", "session_event_trace", "session_search", "session_trace", "list_session", "list_workspace" -> "sessions"
    "cua" -> "computer"
    "stagehand_act", "stagehand_extract", "stagehand_navigate", "stagehand_observe", "stagehand_screenshot", "stagehand_tabs" -> "browser"
    "im_history", "im_members", "im_read", "im_read_file", "im_read_image", "im_reply", "im_send", "im_send_file" -> "messages"
    "skill" -> "skills"
    "present" -> "deliverables"
    "plugin_manager", "plugin_market", "cordis_define", "cordis_run", "cordis_stop", "cordis_undefine", "cordis_inspect", "cordis_inspect_list", "cordis_inspect_query", "cordis_inspect_self", "cordis_package_inspect", "cordis_runtime_inspect" -> "plugins"
    "workflow", "ralph" -> "workflows"
    else -> if (toolName.startsWith("subagent_")) "agents" else null
}

internal fun toolActivityLabelFor(activity: String): String = when (activity) {
    "read" -> "读取文件"
    "search" -> "查找文本"
    "edit" -> "编辑文件"
    "commands" -> "运行命令"
    "web" -> "联网"
    "agents" -> "子智能体"
    "plan" -> "计划"
    "questions" -> "提问"
    "tasks" -> "管理任务"
    "sessions" -> "读取会话"
    "computer" -> "操作电脑"
    "browser" -> "操作浏览器"
    "messages" -> "消息"
    "skills" -> "加载技能"
    "deliverables" -> "交付文件"
    "plugins" -> "管理插件"
    "workflows" -> "工作流"
    else -> "工具调用"
}

/** 工具所属活动名；未知工具返回 null（程序头按共享活动判断是否降级为「工具调用」）。 */
internal fun toolActivityLabel(toolName: String): String? = toolActivityKey(toolName)?.let { toolActivityLabelFor(it) }

internal fun toolDisplayLabel(toolName: String): String = toolTitleLabel(toolName)

private fun firstNonBlank(vararg values: String): String = values.firstOrNull { it.isNotBlank() }.orEmpty()

private fun jsonStringList(obj: JSONObject, key: String): String {
    val arr = obj.optJSONArray(key) ?: return ""
    val parts = ArrayList<String>()
    for (i in 0 until arr.length()) {
        val v = arr.optString(i, "")
        if (v.isNotBlank()) parts += toolFirstLine(v)
    }
    return parts.joinToString(", ")
}

/** 从参数推导折叠行摘要（对齐 web argumentSummary + SUMMARY_KEYS：文件工具用 path，web_fetch 用 url，bash 用 description/command）。 */
internal fun toolSummaryBase(toolName: String, argsJson: String): String {
    val obj = toolArgsObject(argsJson) ?: return toolFirstLine(argsJson)
    val description = jsonText(obj, "description").ifBlank { jsonText(obj, "summary") }
    val path = firstNonBlank(jsonText(obj, "file_path"), jsonText(obj, "path"))
    val raw = when (toolRowVariant(toolName)) {
        ToolRowVariant.Read -> when (toolName) {
            "web_fetch" -> firstNonBlank(jsonText(obj, "url"), description)
            else -> firstNonBlank(path, description)
        }
        ToolRowVariant.Write -> firstNonBlank(path, description)
        ToolRowVariant.Edit -> when (toolName) {
            "apply_patch" -> firstNonBlank(applyPatchSummary(obj), description)
            else -> firstNonBlank(path, description)
        }
        ToolRowVariant.Bash -> firstNonBlank(description, jsonText(obj, "command"))
        ToolRowVariant.Search -> firstNonBlank(
            description, jsonStringList(obj, "queries"), jsonText(obj, "query"), jsonText(obj, "pattern"), jsonText(obj, "url"), path,
        )
        ToolRowVariant.Code -> description
        ToolRowVariant.Others -> if (toolName == "exit_plan_mode") {
            firstNonBlank(planMarkdownTitle(jsonText(obj, "plan")), description)
        } else if (toolName == "skill") {
            firstNonBlank(jsonText(obj, "name"), description)
        } else if (toolName == "todo_write") {
            parseTodoToolItems(argsJson)?.let(::todoToolSummary) ?: firstNonBlank(description)
        } else if (toolName == "ask_user_question") {
            parseAskQuestionArgs(argsJson)?.let { askQuestionSummary(it, null) } ?: firstNonBlank(description)
        } else if (description.isNotBlank()) {
            description
        } else {
            var found = ""
            val keys = obj.keys()
            while (keys.hasNext() && found.isBlank()) {
                val k = keys.next()
                if (k == "code" || k == "command") continue
                found = jsonText(obj, k)
            }
            found
        }
    }
    return toolFirstLine(raw)
}

/** 计划 Markdown 的标题：取首个 # 标题；无标题回退首行非空文本，再回退「计划」。用于计划工具卡片与摘要。 */
internal fun planMarkdownTitle(plan: String): String {
    val heading = plan.lineSequence().map { it.trim() }.firstOrNull { Regex("^#{1,6}\\s+\\S").containsMatchIn(it) }
    val headingText = heading?.replaceFirst(Regex("^#{1,6}\\s+"), "")?.trim().orEmpty()
    if (headingText.isNotEmpty()) return headingText
    return plan.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(120) ?: "计划"
}

private fun applyPatchSummary(obj: JSONObject): String {
    val patch = jsonText(obj, "patch")
    if (patch.isBlank()) return ""
    val targets = ArrayList<String>()
    patch.lineSequence().forEach { line ->
        val update = Regex("^\\*\\*\\* (?:Add|Update|Delete) File: (.+)$").find(line.trim())
        if (update != null) targets += update.groupValues[1].trim()
        val move = Regex("^\\*\\*\\* Move to: (.+)$").find(line.trim())
        if (move != null && targets.isNotEmpty()) {
            targets[targets.size - 1] = targets.last() + " → " + move.groupValues[1].trim()
        }
    }
    return targets.joinToString(", ")
}

/** 文件行摘要的原始路径（用于加 相对路径与点状下划线）；web_fetch 的 URL 单独返回。 */
internal fun toolSummaryPath(toolName: String, argsJson: String): String? {
    if (toolName == "web_fetch") return null
    val variant = toolRowVariant(toolName)
    if (variant != ToolRowVariant.Read && variant != ToolRowVariant.Write && variant != ToolRowVariant.Edit) return null
    if (toolName == "apply_patch") return null
    val obj = toolArgsObject(argsJson) ?: return null
    return firstNonBlank(jsonText(obj, "file_path"), jsonText(obj, "path")).ifBlank { null }
}

internal fun toolSummaryUrl(toolName: String, argsJson: String): String? {
    if (toolName != "web_fetch") return null
    val obj = toolArgsObject(argsJson) ?: return null
    return toolFirstLine(jsonText(obj, "url")).ifBlank { null }
}

/** web FileMutationRow：write/edit/apply_patch 的输入内容大小后缀（ceil(chars/1024)KB）。 */
internal fun toolContentSizeSuffix(toolName: String, argsJson: String): String? {
    val variant = toolRowVariant(toolName)
    if (variant != ToolRowVariant.Write && variant != ToolRowVariant.Edit) return null
    val obj = toolArgsObject(argsJson) ?: return null
    var total = 0
    var any = false
    for (key in listOf("content", "old_string", "new_string")) {
        if (!obj.has(key)) continue
        any = true
        total += obj.optString(key, "").length
    }
    if (!any) return null
    val kb = (total + 1023) / 1024
    return kb.toString() + "KB"
}

/** 对齐 web relativizeToCwd + abbreviateHomePath：先剥工作区根，再把宿主 home 缩成 ~。 */
internal fun displayToolPath(raw: String, cwd: String, home: String): String {
    val source = toolFirstLine(raw)
    if (source.isBlank()) return ""
    var path = source
    val root = cwd.trim().trimEnd('/')
    if (root.isNotEmpty() && !root.contains('\\') && path.startsWith(root + "/")) path = path.substring(root.length + 1)
    val hostHome = home.trim().trimEnd('/')
    val windows = hostHome.contains('\\') || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(hostHome) || path.contains('\\')
    if (hostHome.isNotEmpty() && hostHome != "/" && !windows) {
        if (path.trimEnd('/') == hostHome) path = "~"
        else if (path.startsWith(hostHome + "/")) path = "~" + path.substring(hostHome.length)
    }
    return path
}

/** 文件链接打开预览时使用的宿主路径（相对路径按会话工作区解析，~ 展开宿主 home）。 */
internal fun resolveToolPath(raw: String, cwd: String, home: String): String {
    val path = raw.trim()
    if (path.isEmpty()) return path
    if (path == "~") return home.ifBlank { path }
    if (path.startsWith("~/")) {
        if (home.isBlank()) return path
        return home.trimEnd('/') + "/" + path.substring(2)
    }
    if (path.startsWith("/") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path)) return path
    val root = cwd.trim().trimEnd('/')
    return if (root.isEmpty()) path else root + "/" + path
}

/** 通用工具根标题：程序调用按共享活动/描述，其余用 web tool.title.*。 */
internal fun chatToolTitle(toolName: String, argsJson: String, subCalls: List<ChatSubCall>): String {
    val description = jsonText(toolArgsObject(argsJson), "description")
    if (isToolProgramCall(toolName, subCalls)) {
        if (subCalls.isEmpty()) return description.ifBlank { "工具调用" }
        val activities = subCalls.map { toolActivityKey(it.name) }
        val shared = activities.firstOrNull()
        return if (shared != null && activities.all { it == shared }) toolActivityLabelFor(shared) else "工具调用"
    }
    return toolTitleLabel(toolName)
}

internal fun chatToolSummary(toolName: String, argsJson: String, subCalls: List<ChatSubCall>): String {
    val description = jsonText(toolArgsObject(argsJson), "description")
    if (isToolProgramCall(toolName, subCalls)) {
        return if (subCalls.isEmpty()) "" else description.take(200)
    }
    val base = toolSummaryBase(toolName, argsJson)
    val summary = if (toolTitleLabel(toolName) == "工具调用") {
        listOf(toolName, base).filter { it.isNotBlank() }.joinToString(" · ")
    } else {
        base
    }
    return summary.take(200)
}

internal fun subCallSummary(name: String, argsJson: String): String = toolSummaryBase(name, argsJson)

/** read 工具结果被 <path>…<content> 包住时只展示正文（对齐 web ReadBlock）。 */
internal fun toolReadContent(result: String): String {
    val trimmed = result.trim()
    val match = Regex("<content>\\n([\\s\\S]*?)\\n</content>").find(trimmed)
    return match?.groupValues?.getOrNull(1)?.trimEnd('\n') ?: trimmed
}

/** 子调用结果/调用参数用于轨迹与展开详情的紧凑预览。 */
internal fun compactPreview(text: String, limit: Int = 140): String {
    val cleaned = text.replace(Regex("\\s+"), " ").trim()
    return if (cleaned.length > limit) cleaned.take(limit) + "…" else cleaned
}

// ── 会话页展示辅助：附件文件大小/扩展名、Turn 尾操作行派生 ─────────────────

internal fun fileExtensionLabel(name: String): String {
    val leaf = name.substringAfterLast('/').substringAfterLast('\\')
    if (leaf.startsWith(".")) return ""
    val ext = leaf.substringAfterLast('.', "")
    return if (ext.isBlank() || ext.length > 8 || ext == leaf) "" else ext.uppercase(Locale.ROOT)
}

internal fun formatAttachmentSize(bytes: Long): String {
    if (bytes < 0L) return ""
    if (bytes < 1024L) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return if (kb < 10.0) "${(kb * 10).roundToInt() / 10.0}KB" else "${kb.roundToInt()}KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return if (mb < 10.0) "${(mb * 10).roundToInt() / 10.0}MB" else "${mb.roundToInt()}MB"
    val gb = mb / 1024.0
    return if (gb < 10.0) "${(gb * 10).roundToInt() / 10.0}GB" else "${gb.roundToInt()}GB"
}

/** 一个已关闭 Turn 的尾部操作行 owner（web TurnTailNodeView 的本地等价）。 */
internal data class ChatTurnTail(
    val turn: Int,
    val anchorRowKey: String,
    val text: String = "",
    val usageTotal: Long? = null,
    val usageInput: Long? = null,
    val usageOutput: Long? = null,
    val usageCacheRead: Long? = null,
    val usageCacheWrite: Long? = null,
    val usageReasoning: Long? = null,
    val usageRoute: String = "",
    val time: Long = 0L,
    val branchable: Boolean = false,
    /** 按 Turn 分支的 session/fork atSeq（turn/end 事件 seq）。 */
    val branchSeq: Long = 0L,
    /** 最终助手消息 id（messageFeedback 的反馈目标）；无持久消息时为空。 */
    val messageId: String = "",
)

/**
 * 为每个已关闭 Turn 计算唯一的尾部操作行：取该 Turn 最后一条有文本的 Assistant 回复承载复制文本/用量/时间/分支，
 * 并把操作行挂到该 Turn 最后一行之后。运行中的 Turn 不产出。
 */
internal fun deriveTurnTails(rows: List<ChatRow>): Map<String, ChatTurnTail> {
    val closedTurns = rows.filter { it.kind == ChatRowKind.TurnHeader && it.turnClosed }.map { it.turn }.toSet()
    if (closedTurns.isEmpty()) return emptyMap()
    val result = LinkedHashMap<String, ChatTurnTail>()
    // Web：每个已完成 Turn 的尾部操作行；分支可用当且仅当最终回复有文本、是 Turn 内最后一项对话内容且非 error 结束，
    // atSeq 使用 turn/end 事件 seq（Host 在 turn 边界切开）。交付物/改动卡片是 tail 扩展，不计入"最后内容"。
    val transcriptKinds = setOf(
        ChatRowKind.User, ChatRowKind.Assistant, ChatRowKind.Reasoning, ChatRowKind.Tool,
        ChatRowKind.Context, ChatRowKind.Command,
    )
    for (turn in closedTurns) {
        val turnRows = rows.filter { it.turn == turn && it.kind != ChatRowKind.TurnHeader && it.kind != ChatRowKind.Command }
        val anchor = turnRows.lastOrNull() ?: rows.lastOrNull { it.turn == turn } ?: continue
        val answers = turnRows.filter { it.kind == ChatRowKind.Assistant }
        val finalAnswer = answers.lastOrNull { it.text.isNotBlank() } ?: answers.lastOrNull()
        val header = rows.lastOrNull { it.kind == ChatRowKind.TurnHeader && it.turn == turn }
        val lastTranscript = rows.lastOrNull { it.turn == turn && it.kind in transcriptKinds }
        val endSeq = header?.turnEndSeq ?: 0L
        val branchable = finalAnswer != null && finalAnswer.text.isNotBlank() &&
            lastTranscript?.key == finalAnswer.key && header?.turnReason != "error" && endSeq > 0L
        result[anchor.key] = ChatTurnTail(
            turn = turn,
            anchorRowKey = anchor.key,
            text = finalAnswer?.text.orEmpty(),
            usageTotal = finalAnswer?.usageTotal,
            usageInput = finalAnswer?.usageInput,
            usageOutput = finalAnswer?.usageOutput,
            usageCacheRead = finalAnswer?.usageCacheRead,
            usageCacheWrite = finalAnswer?.usageCacheWrite,
            usageReasoning = finalAnswer?.usageReasoning,
            usageRoute = finalAnswer?.usageRoute.orEmpty(),
            time = finalAnswer?.time ?: header?.turnEndTime?.takeIf { it > 0L } ?: anchor.time,
            branchable = branchable,
            branchSeq = endSeq,
            messageId = finalAnswer?.messageId.orEmpty(),
        )
    }
    return result
}

// ── slash 指令展示与解析（对齐手机 web 的中文标签/别名，服务端仍只收规范英文名）──────

internal data class ChatCommandFace(
    val label: String,
    val token: String,
    val description: String,
    val iconRes: Int,
)

internal data class ChatCommandInvocation(
    val canonicalLine: String,
    val descriptor: NativeCommandDescriptor,
)

private data class BuiltinCommandFace(
    val key: String,
    val definitionSuffix: String,
    val label: String,
    val token: String,
    val description: String,
    val iconRes: Int,
)

// 顺序与 web 指令菜单的「添加」区一致：目标/计划/反馈/压缩/权限/下载日志。
private val BUILTIN_COMMAND_FACES = listOf(
    BuiltinCommandFace("goal", "dsh-command-goal", "目标", "目标", "设置或查看长期任务目标", R.drawable.lucide_ic_sparkle),
    BuiltinCommandFace("plan", "dsh-plan-mode", "计划", "计划", "进入或退出计划模式", R.drawable.lucide_ic_list),
    BuiltinCommandFace("feedback", "dsh-command-feedback", "反馈", "反馈", "发送关于当前会话的反馈", R.drawable.lucide_ic_message_circle),
    BuiltinCommandFace("compact", "dsh-command-compact", "压缩", "压缩", "压缩以上对话内容", R.drawable.lucide_ic_archive),
    BuiltinCommandFace("permission", "dsh-permission-presets", "权限", "权限", "切换权限预设（沙箱模式与审批策略）", R.drawable.lucide_ic_shield_alert),
    BuiltinCommandFace("export", "dsh-session-log-export", "下载日志", "导出", "将当前会话内容导出为 ZIP", R.drawable.lucide_ic_download),
)

private fun builtinCommandFace(name: String, definitionId: String = ""): BuiltinCommandFace? =
    BUILTIN_COMMAND_FACES.firstOrNull { face ->
        (definitionId.isNotBlank() && definitionId.endsWith(face.definitionSuffix)) || face.key == name
    }

internal fun chatCommandFace(name: String, definitionId: String = "", description: String = ""): ChatCommandFace {
    val builtin = builtinCommandFace(name, definitionId)
    return if (builtin != null) {
        ChatCommandFace(builtin.label, builtin.token, builtin.description, builtin.iconRes)
    } else {
        ChatCommandFace(name, name, description.ifBlank { "自定义指令" }, R.drawable.lucide_ic_terminal)
    }
}

/** 菜单/指令卡片的排序：内置指令按 web 顺序，自定义指令排在其后并保持目录顺序。 */
internal fun orderedCommandDescriptors(commands: List<NativeCommandDescriptor>): List<NativeCommandDescriptor> {
    val rank = mapOf("goal" to 0, "plan" to 1, "feedback" to 2, "compact" to 3, "permission" to 4, "export" to 5)
    return commands.sortedBy { builtinCommandFace(it.name, it.definitionId)?.let { face -> rank[face.key] } ?: 99 }
}

/**
 * 把输入框里的 slash 行解析为服务端可执行的规范行。
 * 支持规范英文名与中文别名（如 `/目标 完成界面` → `/goal 完成界面`）；不匹配时返回 null（按普通消息发送）。
 */
internal fun chatCommandInvocation(input: String, commands: List<NativeCommandDescriptor>): ChatCommandInvocation? {
    val trimmed = input.trimStart()
    if (!trimmed.startsWith("/")) return null
    val body = trimmed.substring(1)
    if (body.isEmpty()) return null
    val ws = body.indexOfFirst { it.isWhitespace() }
    val token = if (ws < 0) body else body.substring(0, ws)
    if (token.isEmpty()) return null
    val rest = if (ws < 0) "" else body.substring(ws)
    val descriptor = commands.firstOrNull { it.name == token }
        ?: commands.firstOrNull { cmd ->
            val face = chatCommandFace(cmd.name, cmd.definitionId, cmd.description)
            face.token == token || face.label == token
        }
        ?: return null
    // 与 web 一致：无 input 的指令只接受裸 token，带参数的行按普通消息发送。
    if (descriptor.inputHint == null && rest.isNotBlank()) return null
    val canonicalRest = if (descriptor.inputHint == null) "" else rest
    return ChatCommandInvocation("/${descriptor.name}$canonicalRest", descriptor)
}

/** Web 的 /feedback 装饰：裸 /feedback（菜单或发送）打开会话级反馈弹窗；带参数仍走 Host command。 */
internal fun shouldOpenSessionFeedback(invocation: ChatCommandInvocation): Boolean =
    invocation.descriptor.name == "feedback" && invocation.canonicalLine.trim() == "/feedback"

/** 把 snapshot 记录与 projections 折叠成状态；支持增量 applyLive。 */
internal class ChatAccumulator {
    private val rows = ArrayList<ChatRow>()
    private val toolIndex = HashMap<String, Int>()
    private val subIndex = HashMap<String, Pair<Int, Int>>()
    private val headerIndex = HashMap<Int, Int>()
    private val turnStartTimes = HashMap<Int, Long>()
    private val stepStartTimes = HashMap<Pair<Int, Int>, Long>()
    private val activeJobs = LinkedHashSet<String>()
    private val inboxTurn = ArrayList<JSONObject>()
    private val inboxSteering = ArrayList<JSONObject>()
    private var streamActive: ActiveStream? = null
    private var streamRetained: ChatStreamingState? = null
    /** Host assistant-stream 每帧 revision 必须连续；跳号/丢帧返回 rebaseline，由 UI 重开 follow 取 snapshot baseline。 */
    private var streamExpectedRevision = 1
    private var openTurn = 0
    private var stats = ChatStats()
    private var hasProjectionTurns = false
    private var hasProjectionTokens = false
    private var lastPromptAt = 0L
    private var modelProvider = ""
    private var modelId = ""
    private var modelEffort = ""
    private var planModeActive = false
    private var planModePending = false
    private var lastTodoItems: List<TodoToolItem>? = null
    private var userQuestions = UserQuestionsProjection()

    fun seed(records: JSONArray?, projections: JSONObject?) {
        applyProjections(projections)
        if (records == null) return
        for (i in 0 until records.length()) {
            val record = records.optJSONObject(i) ?: continue
            applyRecord(record, live = false)
        }
    }

    fun applyLive(record: JSONObject) {
        applyRecord(record, live = true)
    }

    private class StreamBlockBuilder(val kind: String, var toolCallId: String = "") {
        val text = StringBuilder()
        val toolArgs = StringBuilder()
        var toolName: String = ""
    }

    private class ActiveStream(
        val attemptId: String,
        val startedAfterSeq: Long,
        val turn: Int,
        val step: Int,
        var nextIndex: Int = 0,
    ) {
        val blocks = sortedMapOf<Int, StreamBlockBuilder>()

        fun toState(settled: Boolean): ChatStreamingState {
            val rendered = blocks.mapNotNull { (blockIndex, block) ->
                when (block.kind) {
                    "reasoning" -> block.text.toString().takeIf { it.isNotBlank() }?.let {
                        ChatStreamingBlock(kind = "reasoning", index = blockIndex, text = it)
                    }
                    "text" -> block.text.toString().takeIf { it.isNotBlank() }?.let {
                        ChatStreamingBlock(kind = "text", index = blockIndex, text = it)
                    }
                    "tool" -> {
                        val name = block.toolName
                        val args = block.toolArgs.toString()
                        if (name.isNotBlank() || args.isNotBlank()) {
                            ChatStreamingBlock(
                                kind = "tool",
                                index = blockIndex,
                                toolCallId = block.toolCallId,
                                toolName = name,
                                toolArgs = args,
                            )
                        } else {
                            null
                        }
                    }
                    else -> null
                }
            }
            return ChatStreamingState(
                attemptId = attemptId,
                turn = turn,
                step = step,
                blocks = rendered,
                settled = settled,
            )
        }
    }

    /** 打开 follow 流时采用 reconnect snapshot 的 assistantStream baseline（仅当请求 opt-in assistantStream）。 */
    fun applyAssistantBaseline(baseline: JSONObject?) {
        streamExpectedRevision = (baseline?.optInt("revision", 0) ?: 0) + 1
        clearStreaming()
        val opening = baseline?.optJSONObject("activeAttempt") ?: return
        val attemptId = opening.optString("attemptId")
        if (attemptId.isBlank()) return
        val active = ActiveStream(
            attemptId = attemptId,
            startedAfterSeq = opening.optLong("startedAfterSeq", 0L),
            turn = opening.optInt("turn", 0),
            step = opening.optInt("step", 0),
        )
        val expanded = expandAssistantRecords(opening.optJSONArray("stream"))
        val nextIndex = opening.optInt("nextIndex", expanded.size).coerceIn(0, expanded.size)
        for (i in 0 until nextIndex) applyStreamChunk(active, expanded[i])
        active.nextIndex = nextIndex
        streamActive = active
    }

    /** 处理 session/follow 的 assistant-stream 帧（start / chunk / end）。@return true 表示帧序不连续，需要重开 follow 取 snapshot baseline。 */
    fun applyAssistantFrame(frame: JSONObject?): Boolean {
        if (frame == null) return false
        val revision = frame.optInt("revision", -1)
        if (revision >= 0) {
            if (revision != streamExpectedRevision) return true
            streamExpectedRevision = revision + 1
        }
        val attemptId = frame.optString("attemptId")
        if (attemptId.isBlank()) return false
        when (frame.optString("type")) {
            "start" -> {
                val existing = streamActive
                if (existing != null) {
                    // 同一 attempt 的重复 start 忽略；活跃流中出现另一 attempt 的 start 说明旧 end 丢失，需要重同步。
                    return existing.attemptId != attemptId
                }
                val active = ActiveStream(
                    attemptId = attemptId,
                    startedAfterSeq = frame.optLong("startedAfterSeq", 0L),
                    turn = frame.optInt("turn", 0),
                    step = frame.optInt("step", 0),
                )
                streamRetained = null
                streamActive = active
                return false
            }
            "chunk" -> {
                val active = streamActive ?: return false
                if (active.attemptId != attemptId) return false
                val index = frame.optInt("index", -1)
                if (index != active.nextIndex) return true
                active.nextIndex = index + 1
                applyStreamChunk(active, frame.optJSONObject("chunk") ?: return false)
                return false
            }
            "end" -> {
                val active = streamActive ?: return false
                if (active.attemptId != attemptId) return false
                val index = frame.optInt("index", -1)
                streamActive = null
                if (index != active.nextIndex) {
                    streamRetained = null
                    return true
                }
                val outcome = frame.optJSONObject("outcome") ?: JSONObject()
                val committedMessage = outcome.optString("kind") == "committed" &&
                    outcome.optString("eventType") == "assistant/message"
                streamRetained = if (committedMessage) active.toState(settled = true) else null
                return false
            }
        }
        return false
    }

    private fun expandAssistantRecords(records: JSONArray?): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        if (records == null) return out
        for (i in 0 until records.length()) {
            val record = records.optJSONObject(i) ?: continue
            when (record.optString("type")) {
                "chunk" -> record.optJSONObject("chunk")?.let { out += it }
                "text-chunks" -> appendTextRecords(out, "text-delta", record)
                "reasoning-chunks" -> appendTextRecords(out, "reasoning-delta", record)
                "tool-call-chunks" -> {
                    val index = record.optInt("index", 0)
                    val id = record.optString("id")
                    val hasName = record.has("name")
                    val name = record.optString("name")
                    val args = record.optJSONArray("args") ?: continue
                    for (j in 0 until args.length()) {
                        val chunk = JSONObject()
                            .put("type", "tool-call-delta")
                            .put("index", index)
                            .put("id", id)
                            .put("argumentsDelta", args.optString(j))
                        if (hasName) chunk.put("name", name)
                        out += chunk
                    }
                }
            }
        }
        return out
    }

    private fun appendTextRecords(out: ArrayList<JSONObject>, type: String, record: JSONObject) {
        val index = record.optInt("index", 0)
        val texts = record.optJSONArray("texts") ?: return
        for (i in 0 until texts.length()) {
            out += JSONObject().put("type", type).put("index", index).put("text", texts.optString(i))
        }
    }

    private fun applyStreamChunk(active: ActiveStream, chunk: JSONObject) {
        val index = chunk.optInt("index", 0)
        when (chunk.optString("type")) {
            "text-delta" -> {
                val block = active.blocks.getOrPut(index) { StreamBlockBuilder("text") }
                if (block.kind == "text") block.text.append(chunk.optString("text"))
            }
            "reasoning-delta" -> {
                val block = active.blocks.getOrPut(index) { StreamBlockBuilder("reasoning") }
                if (block.kind == "reasoning") block.text.append(chunk.optString("text"))
            }
            "tool-call-delta" -> {
                val id = chunk.optString("id")
                val block = active.blocks.getOrPut(index) { StreamBlockBuilder("tool", id) }
                if (block.kind == "tool") {
                    if (block.toolCallId.isBlank() && id.isNotBlank()) block.toolCallId = id
                    val name = chunk.optString("name")
                    if (name.isNotBlank()) block.toolName = name
                    block.toolArgs.append(chunk.optString("argumentsDelta"))
                }
            }
            "block-end" -> {
                // block-end 携带权威完整 block：适配器只发 block-end（无 delta）时也要创建/替换，
                // 与 delta 累积不一致时以 block-end 为准（对齐 Host BlockAssembler）。
                val block = chunk.optJSONObject("block") ?: return
                val type = block.optString("type")
                when (type) {
                    "text", "reasoning" -> {
                        val kind = if (type == "text") "text" else "reasoning"
                        val text = block.optString("text")
                        val existing = active.blocks[index]
                        if (existing != null && existing.kind == kind) {
                            if (text.isNotEmpty()) {
                                existing.text.clear()
                                existing.text.append(text)
                            }
                        } else if (text.isNotBlank()) {
                            val created = StreamBlockBuilder(kind)
                            created.text.append(text)
                            active.blocks[index] = created
                        }
                    }
                    "tool-call" -> {
                        val id = block.optString("id")
                        val target = active.blocks[index] ?: StreamBlockBuilder("tool", id).also { active.blocks[index] = it }
                        if (target.kind == "tool") {
                            if (id.isNotBlank()) target.toolCallId = id
                            val name = block.optString("name")
                            if (name.isNotBlank()) target.toolName = name
                            val arguments = block.optString("arguments")
                            if (arguments.isNotEmpty()) {
                                target.toolArgs.clear()
                                target.toolArgs.append(arguments)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun clearStreamingFor(turn: Int, step: Int = 0) {
        val active = streamActive
        if (active != null && (turn <= 0 || (active.turn == turn && (step <= 0 || active.step == step)))) {
            streamActive = null
        }
        val retained = streamRetained
        if (retained != null && (turn <= 0 || (retained.turn == turn && (step <= 0 || retained.step == step)))) {
            streamRetained = null
        }
    }

    private fun clearStreaming() {
        streamActive = null
        streamRetained = null
    }

    /** 用 session/projections 的 inbox 值整体替换（发送/队列操作后的对账兜底）。 */
    fun replaceInbox(inbox: JSONObject?) {
        inboxTurn.clear()
        inboxSteering.clear()
        fillInboxList(inboxTurn, inbox?.optJSONArray("next-turn"))
        fillInboxList(inboxSteering, inbox?.optJSONArray("next-step"))
    }

    private fun fillInboxList(target: ArrayList<JSONObject>, array: JSONArray?) {
        if (array == null) return
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { target += it }
        }
    }

    /** 实时 agent/inbox/spliced：与 Host inbox projection 的 fold 保持同一 splice 语义。 */
    private fun applyInboxSplice(data: JSONObject) {
        val list = when (data.optString("target")) {
            "next-turn" -> inboxTurn
            "next-step" -> inboxSteering
            else -> return
        }
        val start = data.optInt("start", -1)
        val removed = data.optInt("removedCount", 0)
        if (start < 0 || start > list.size || removed < 0 || start + removed > list.size) return
        repeat(removed) { list.removeAt(start) }
        val inserted = data.optJSONArray("inserted") ?: return
        val newItems = ArrayList<JSONObject>()
        for (i in 0 until inserted.length()) {
            inserted.optJSONObject(i)?.let { newItems += it }
        }
        list.addAll(start, newItems)
    }

    fun state(): ChatState {
        val runningStart = if (openTurn != 0) {
            turnStartTimes[openTurn]?.takeIf { it > 0L } ?: lastPromptAt
        } else {
            lastPromptAt
        }
        val rowsNow = rows.toList()
        val durableUserIds = rowsNow.asSequence()
            .filter { it.kind == ChatRowKind.User }
            .map { it.messageId }
            .filter { it.isNotBlank() }
            .toHashSet()
        val queued = inboxTurn.mapNotNull(::parseQueuedInput)
        val steering = inboxSteering.mapNotNull(::parseQueuedInput)
            .filter { it.sourceKind == "user" && it.id.isNotBlank() && it.id !in durableUserIds }
        return ChatState(
            rows = rowsNow,
            stats = stats,
            runningTurnStart = runningStart,
            lastPromptAt = lastPromptAt,
            modelProvider = modelProvider,
            modelId = modelId,
            modelEffort = modelEffort,
            backgroundJobs = activeJobs.size,
            queuedInputs = queued,
            pendingSteering = steering,
            streaming = streamActive?.toState(settled = false) ?: streamRetained,
            planModeActive = planModeActive,
            planModePending = planModePending,
            userQuestions = userQuestions,
        )
    }

    fun applyProjections(projections: JSONObject?) {
        if (projections == null) return
        val values = projections.optJSONObject("values") ?: projections
        values.optJSONObject("plan")?.let { plan ->
            planModeActive = plan.optBoolean("active", false)
            planModePending = plan.optBoolean("pending", false)
        }
        values.optJSONObject("userQuestions")?.let { projection ->
            userQuestions = parseUserQuestionsProjection(projection) ?: UserQuestionsProjection()
        }
        values.optJSONObject("sessionStats")?.let { s ->
            hasProjectionTurns = true
            stats = stats.copy(
                turns = s.optInt("turns", stats.turns),
                steps = s.optInt("steps", stats.steps),
                decodeMs = s.optLong("decodeMs", stats.decodeMs),
                decodeTokens = s.optLong("decodeTokens", stats.decodeTokens),
            )
        }
        values.optJSONObject("tokenUsage")?.let { u ->
            hasProjectionTokens = true
            stats = stats.copy(
                uncachedInputTokens = u.optLong("uncachedInputTokens", stats.uncachedInputTokens),
                outputTokens = u.optLong("outputTokens", stats.outputTokens),
                cacheReadTokens = u.optLong("cacheReadTokens", stats.cacheReadTokens),
                cacheWriteTokens = u.optLong("cacheWriteTokens", stats.cacheWriteTokens),
            )
        }
        values.optJSONObject("contextPressure")?.let { c ->
            stats = stats.copy(
                pressureTokens = c.optLong("pressureTokens", stats.pressureTokens),
                contextWindow = c.optLong("contextWindow", stats.contextWindow),
            )
        }
        val selection = values.optJSONObject("modelSelection")
        val next = selection?.optJSONObject("next") ?: selection?.optJSONObject("lastUsed")
        if (next != null) {
            if (modelProvider.isBlank()) modelProvider = jsonText(next, "provider")
            if (modelId.isBlank()) modelId = jsonText(next, "model")
        }
        values.optJSONObject("sessionListMetadata")?.let { meta ->
            val t = meta.optLong("lastPromptAt", 0L)
            if (t > 0L) lastPromptAt = max(lastPromptAt, t)
        }
        values.optJSONObject("inbox")?.let { replaceInbox(it) }
    }

    private fun appendRow(row: ChatRow) {
        rows.add(row)
        val idx = rows.size - 1
        when (row.kind) {
            ChatRowKind.Tool -> {
                if (row.toolCallId.isNotEmpty()) toolIndex[row.toolCallId] = idx
                row.subCalls.forEachIndexed { j, sc -> if (sc.callId.isNotEmpty()) subIndex[sc.callId] = idx to j }
            }
            ChatRowKind.TurnHeader -> headerIndex[row.turn] = idx
            else -> {}
        }
    }

    private fun reindex() {
        toolIndex.clear()
        subIndex.clear()
        headerIndex.clear()
        rows.forEachIndexed { i, row ->
            when (row.kind) {
                ChatRowKind.Tool -> {
                    if (row.toolCallId.isNotEmpty()) toolIndex[row.toolCallId] = i
                    row.subCalls.forEachIndexed { j, sc -> if (sc.callId.isNotEmpty()) subIndex[sc.callId] = i to j }
                }
                ChatRowKind.TurnHeader -> headerIndex[row.turn] = i
                else -> {}
            }
        }
    }

    // 用户消息之后、该 Turn 第一条过程/回答之前插入 Turn 头；运行中隐藏，结束后显示。
    private fun ensureTurnHeader(turn: Int, seq: Long, time: Long) {
        if (turn <= 0 || headerIndex.containsKey(turn)) return
        val header = ChatRow(
            key = "turn:$turn",
            seq = seq,
            kind = ChatRowKind.TurnHeader,
            time = time,
            turn = turn,
            turnClosed = false,
            turnStartTime = turnStartTimes[turn] ?: 0L,
        )
        var idx = rows.size
        for (i in rows.indices.reversed()) {
            val r = rows[i]
            if (r.turn == turn && r.kind == ChatRowKind.User) { idx = i + 1; break }
        }
        if (idx >= rows.size) {
            rows.add(header)
            headerIndex[turn] = rows.size - 1
        } else {
            rows.add(idx, header)
            reindex()
        }
    }

    private fun closeTurnHeader(turn: Int, seq: Long, time: Long, reason: String) {
        ensureTurnHeader(turn, seq, time)
        val idx = headerIndex[turn] ?: return
        val row = rows[idx]
        rows[idx] = row.copy(
            turnClosed = true,
            turnEndSeq = seq,
            turnEndTime = time,
            turnReason = reason,
            turnStartTime = if (row.turnStartTime > 0L) row.turnStartTime else (turnStartTimes[turn] ?: 0L),
        )
    }

    // slash 指令：command/run 建行；command/done 按 commandId 回填结果（含配对缺失时仅 done 的兜底）。
    private fun applyCommandRun(data: JSONObject, seq: Long, time: Long) {
        val id = jsonText(data, "commandId")
        if (id.isEmpty()) return
        appendRow(ChatRow(
            key = "command:$id",
            seq = seq,
            kind = ChatRowKind.Command,
            time = time,
            commandId = id,
            commandName = jsonText(data, "name"),
            commandArgs = data.optString("args").trim(),
            commandDone = false,
        ))
    }

    private fun applyCommandDone(data: JSONObject, seq: Long, time: Long) {
        val id = jsonText(data, "commandId")
        if (id.isEmpty()) return
        val kind = jsonText(data, "kind")
        val text = jsonText(data, "text").trim()
        val idx = rows.indexOfLast { it.kind == ChatRowKind.Command && it.commandId == id }
        if (idx >= 0) {
            rows[idx] = rows[idx].copy(commandDone = true, commandOk = kind != "error", commandText = text)
        } else {
            appendRow(ChatRow(
                key = "command:$id",
                seq = seq,
                kind = ChatRowKind.Command,
                time = time,
                commandId = id,
                commandDone = true,
                commandOk = kind != "error",
                commandText = text,
            ))
        }
    }

    private fun applyRecord(record: JSONObject, live: Boolean) {
        val event = record.optJSONObject("event") ?: record
        val seq = event.optLong("seq")
        val time = event.optLong("time")
        val type = event.optString("type")
        val data = event.optJSONObject("data") ?: JSONObject()
        when (type) {
            "turn/start" -> {
                val turn = data.optInt("turn", 0)
                if (turn > 0) {
                    if (live) clearStreaming()
                    turnStartTimes[turn] = time
                    openTurn = turn
                    if (live || !hasProjectionTurns) stats = stats.copy(turns = max(stats.turns, turn))
                }
            }
            "turn/end" -> {
                val turn = data.optInt("turn", openTurn)
                val reason = jsonText(data.optJSONObject("reason"), "kind")
                if (turn > 0) {
                    closeTurnHeader(turn, seq, time, reason)
                    if (live || !hasProjectionTurns) stats = stats.copy(turns = max(stats.turns, turn))
                    if (openTurn == turn) openTurn = 0
                    if (live) clearStreaming()
                }
            }
            "step/start" -> {
                val turn = data.optInt("turn", 0)
                val step = data.optInt("step", 0)
                if (turn > 0 && step > 0) stepStartTimes[turn to step] = time
            }
            "step/end" -> {
                if (live) clearStreamingFor(data.optInt("turn", openTurn), data.optInt("step", 0))
            }
            "assistant/attempt" -> {
                if (live) clearStreamingFor(data.optInt("turn", openTurn), data.optInt("step", 0))
            }
            "request/header" -> {
                val config = data.optJSONObject("header")?.optJSONObject("config") ?: return
                val provider = jsonText(config, "provider")
                val model = jsonText(config, "model")
                if (provider.isNotBlank()) modelProvider = provider
                if (model.isNotBlank()) modelId = model
                val effort = jsonText(config, "reasoningEffort")
                if (effort.isNotBlank()) modelEffort = effort
            }
            "request/context" -> {
                val window = data.optLong("contextWindow", 0L)
                if (window > 0L) stats = stats.copy(contextWindow = window)
            }
            "command/run" -> applyCommandRun(data, seq, time)
            "command/done" -> applyCommandDone(data, seq, time)
            "user/message" -> applyUserMessage(data, seq, time)
            "agent/inbox/spliced" -> if (live) applyInboxSplice(data)
            "assistant/message" -> applyAssistantMessage(data, seq, time, live)
            "job/registered" -> {
                val id = jsonText(data, "jobId")
                if (id.isNotBlank()) activeJobs += id
            }
            "job/settled" -> {
                val id = jsonText(data, "jobId")
                if (id.isNotBlank()) activeJobs -= id
            }
            "tool/call" -> applyToolCall(data, seq, time)
            "tool/result" -> applyToolResult(data, seq, time)
            "tool/ptc-dispatch-start" -> applyPtcDispatchStart(data, seq, time)
            "tool/ptc-dispatch" -> applyPtcDispatch(data, seq, time)
            "deliverables/presented" -> applyDeliverables(data, seq, time)
            "workspace/changes" -> applyWorkspaceChanges(data, seq, time)
            "compaction/end" -> {
                // 压缩期间的过程事件在 web 中折叠为分隔行；这里仅保留一条上下文行避免信息丢失。
                val turn = currentTurnFor(data)
                if (turn > 0) ensureTurnHeader(turn, seq, time)
                val existing = rows.indexOfLast { it.kind == ChatRowKind.Context && it.contextSource == "compaction" && it.turn == turn }
                if (existing < 0) {
                    appendRow(ChatRow(key = "compaction:${seq}", seq = seq, kind = ChatRowKind.Context, time = time, turn = turn, contextSource = "compaction", contextSummary = "上下文已压缩", contextBody = "对话历史已压缩以释放上下文。"))
                }
            }
            else -> {}
        }
    }

    private fun currentTurnFor(data: JSONObject): Int {
        val t = data.optInt("turn", 0)
        return if (t > 0) t else openTurn
    }

    private fun applyUserMessage(data: JSONObject, seq: Long, time: Long) {
        val source = data.optJSONObject("source")
        val kind = jsonText(source, "kind")
        val parsed = parseContent(data)
        val turn = currentTurnFor(data)
        if (kind == "user" || kind == "user-question-reply") {
            if (parsed.text.isEmpty() && parsed.images.isEmpty() && parsed.files.isEmpty()) return
            appendRow(ChatRow(key = "$seq:u", seq = seq, kind = ChatRowKind.User, time = time, turn = turn, text = parsed.text, images = parsed.images, files = parsed.files, messageId = data.optString("id")))
            lastPromptAt = max(lastPromptAt, time)
            return
        }
        val label = contextProducerLabel(kind)
        val summary = if (kind == "runtime-context") label else jsonText(source, "summary").ifBlank { label }
        val sections = source?.optJSONArray("sections")
        val body = buildString {
            if (parsed.text.isNotEmpty()) append(parsed.text)
            if (sections != null) {
                for (i in 0 until sections.length()) {
                    val s = sections.optJSONObject(i) ?: continue
                    val name = s.optString("name")
                    val text = s.optString("text")
                    if (text.isBlank()) continue
                    if (isNotEmpty()) append("\n\n")
                    if (name.isNotBlank()) append("[").append(name).append("]\n")
                    append(text)
                }
            }
        }.take(12000)
        ensureTurnHeader(turn, seq, time)
        appendRow(ChatRow(key = "$seq:c", seq = seq, kind = ChatRowKind.Context, time = time, turn = turn, contextSource = label, contextSummary = summary, contextBody = body))
    }

    private fun applyAssistantMessage(data: JSONObject, seq: Long, time: Long, live: Boolean) {
        val turn = data.optInt("turn", openTurn)
        val step = data.optInt("step", 0)
        val parsed = parseContent(data.optJSONObject("message"))
        val usage = data.optJSONObject("usage")
        val usageInput = usage?.optLong("inputTokens", 0L) ?: 0L
        val usageOutput = usage?.optLong("outputTokens", 0L) ?: 0L
        val usageCacheRead = usage?.optLong("cacheReadTokens", 0L) ?: 0L
        val usageCacheWrite = usage?.optLong("cacheWriteTokens", 0L) ?: 0L
        val usageTotal = usage?.optLong("totalTokens", usageInput + usageOutput + usageCacheRead + usageCacheWrite) ?: (usageInput + usageOutput + usageCacheRead + usageCacheWrite)
        val usageInputOpt = if (usage?.has("inputTokens") == true) usage.optLong("inputTokens", 0L) else null
        val usageOutputOpt = if (usage?.has("outputTokens") == true) usage.optLong("outputTokens", 0L) else null
        val usageCacheReadOpt = if (usage?.has("cacheReadTokens") == true) usage.optLong("cacheReadTokens", 0L) else null
        val usageCacheWriteOpt = if (usage?.has("cacheWriteTokens") == true) usage.optLong("cacheWriteTokens", 0L) else null
        val usageReasoningOpt = if (usage?.has("reasoningTokens") == true) usage.optLong("reasoningTokens", 0L) else null
        val messageSource = data.optJSONObject("message")?.optJSONObject("source")
        val routeProvider = messageSource?.optString("provider", "").orEmpty().trim()
        val routeModel = messageSource?.optString("model", "").orEmpty().trim()
        val usageRoute = if (routeProvider.isNotEmpty() && routeModel.isNotEmpty()) routeProvider + " / " + routeModel else routeModel
        val counts = live || !hasProjectionTurns
        val countsTokens = live || !hasProjectionTokens
        if (counts) stats = stats.copy(steps = stats.steps + 1)
        if (countsTokens) stats = stats.copy(
            uncachedInputTokens = stats.uncachedInputTokens + usageInput,
            outputTokens = stats.outputTokens + usageOutput,
            cacheReadTokens = stats.cacheReadTokens + usageCacheRead,
            cacheWriteTokens = stats.cacheWriteTokens + usageCacheWrite,
        )
        val promptTokens = usageTotal - usageOutput
        if (promptTokens > 0L && (live || !hasProjectionTurns)) stats = stats.copy(pressureTokens = max(stats.pressureTokens, promptTokens))
        val stepStart = stepStartTimes[turn to step]
        if ((live || !hasProjectionTurns) && stepStart != null && time > stepStart && usageOutput > 0L) {
            stats = stats.copy(decodeTokens = stats.decodeTokens + usageOutput, decodeMs = stats.decodeMs + (time - stepStart))
        }
        if (turn > 0) ensureTurnHeader(turn, seq, time)
        if (parsed.reasoning.isNotBlank()) {
            appendRow(ChatRow(key = "$seq:r", seq = seq, kind = ChatRowKind.Reasoning, time = time, turn = turn, step = step, text = parsed.reasoning))
        }
        if (parsed.text.isNotEmpty() || parsed.images.isNotEmpty()) {
            appendRow(ChatRow(key = "$seq:a", seq = seq, kind = ChatRowKind.Assistant, time = time, turn = turn, step = step, text = parsed.text, images = parsed.images, usageTotal = usageTotal, usageOutput = usageOutput, usageInput = usageInputOpt, usageCacheRead = usageCacheReadOpt, usageCacheWrite = usageCacheWriteOpt, usageReasoning = usageReasoningOpt, usageRoute = usageRoute, messageId = data.optJSONObject("message")?.optString("id").orEmpty()))
        }
        if (live) clearStreamingFor(turn, step)
    }

    private fun applyToolCall(data: JSONObject, seq: Long, time: Long) {
        val name = jsonText(data, "name")
        if (name.isEmpty()) return
        val callId = jsonText(data, "callId")
        val turn = currentTurnFor(data)
        val step = data.optInt("step", 0)
        val args = jsonText(data, "arguments")
        val previousTodos = if (name == "todo_write") lastTodoItems else null
        if (name == "todo_write") {
            parseTodoToolItems(args)?.let { lastTodoItems = it }
        }
        if (turn > 0) ensureTurnHeader(turn, seq, time)
        val row = ChatRow(
            key = "tool:$callId",
            seq = seq,
            kind = ChatRowKind.Tool,
            time = time,
            turn = turn,
            step = step,
            toolName = name,
            toolArgs = args,
            todoBaseline = previousTodos,
            toolCallId = callId,
            toolDone = false,
            toolTitle = chatToolTitle(name, args, emptyList()),
            toolSummary = chatToolSummary(name, args, emptyList()),
        )
        appendRow(row)
    }

    private fun applyToolResult(data: JSONObject, seq: Long, time: Long) {
        val message = data.optJSONObject("message")
        val callId = jsonText(message, "toolCallId").ifEmpty { jsonText(message?.optJSONObject("source"), "callId") }
        if (callId.isEmpty()) return
        val parsed = parseContent(message)
        val isError = message?.optBoolean("isError") == true || data.optJSONObject("error") != null
        val errorDetails = toolErrorDetailsFromResult(data)
        val meta = toolMetaFromResult(data)
        val idx = toolIndex[callId] ?: return
        val row = rows[idx]
        rows[idx] = row.copy(
            toolResult = parsed.text,
            toolMeta = row.toolMeta.ifBlank { meta },
            toolImages = parsed.images,
            toolError = row.toolError || isError,
            toolErrorCode = row.toolErrorCode.ifBlank { errorDetails.code },
            toolErrorName = row.toolErrorName.ifBlank { errorDetails.name },
            toolErrorReason = row.toolErrorReason.ifBlank { errorDetails.reason },
            toolDone = true,
        )
    }

    private fun applyPtcDispatchStart(data: JSONObject, seq: Long, time: Long) {
        val rootCallId = jsonText(data, "rootCallId")
        val subId = jsonText(data, "subCallId")
        val name = jsonText(data, "name")
        if (rootCallId.isEmpty() || subId.isEmpty() || name.isEmpty()) return
        val rootIdx = toolIndex[rootCallId] ?: return
        val argsObj = data.optJSONObject("arguments")
        val args = argsObj?.toString() ?: jsonText(data, "arguments")
        val root = rows[rootIdx]
        val existing = root.subCalls.indexOfFirst { it.callId == subId }
        val sub = ChatSubCall(callId = subId, parentCallId = jsonText(data, "parentCallId"), name = name, argsJson = args, done = false)
        val nextSubs = if (existing >= 0) root.subCalls.toMutableList().also { it[existing] = sub } else root.subCalls + sub
        rows[rootIdx] = root.copy(
            subCalls = nextSubs,
            toolTitle = chatToolTitle(root.toolName, root.toolArgs, nextSubs),
            toolSummary = chatToolSummary(root.toolName, root.toolArgs, nextSubs),
        )
        subIndex[subId] = rootIdx to nextSubs.indexOfFirst { it.callId == subId }
    }

    private fun applyPtcDispatch(data: JSONObject, seq: Long, time: Long) {
        val rootCallId = jsonText(data, "rootCallId")
        val subId = jsonText(data, "subCallId")
        val name = jsonText(data, "name")
        if (rootCallId.isEmpty() || subId.isEmpty() || name.isEmpty()) return
        val rootIdx = toolIndex[rootCallId] ?: return
        val root = rows[rootIdx]
        val argsObj = data.optJSONObject("arguments")
        val args = argsObj?.toString() ?: jsonText(data, "arguments")
        val content = parseContent(JSONObject().put("content", data.optJSONArray("content") ?: JSONArray()))
        val isError = data.optBoolean("isError")
        val existing = root.subCalls.indexOfFirst { it.callId == subId }
        val sub = ChatSubCall(
            callId = subId,
            parentCallId = jsonText(data, "parentCallId"),
            name = name,
            argsJson = args.ifEmpty { root.subCalls.getOrNull(existing)?.argsJson.orEmpty() },
            result = content.text,
            images = content.images,
            isError = isError,
            done = true,
        )
        val nextSubs = if (existing >= 0) root.subCalls.toMutableList().also { it[existing] = sub } else root.subCalls + sub
        rows[rootIdx] = root.copy(subCalls = nextSubs, toolTitle = chatToolTitle(root.toolName, root.toolArgs, nextSubs), toolSummary = chatToolSummary(root.toolName, root.toolArgs, nextSubs))
        subIndex[subId] = rootIdx to nextSubs.indexOfFirst { it.callId == subId }
    }

    private fun applyDeliverables(data: JSONObject, seq: Long, time: Long) {
        val files = data.optJSONArray("files") ?: return
        val deliverables = ArrayList<NativeDeliverable>()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val path = f.optString("path", "")
            if (path.isNotEmpty()) deliverables += NativeDeliverable(path, f.optString("description", ""))
        }
        if (deliverables.isEmpty()) return
        val turn = currentTurnFor(data)
        if (turn > 0) ensureTurnHeader(turn, seq, time)
        appendRow(ChatRow(key = "$seq:d", seq = seq, kind = ChatRowKind.Deliverables, time = time, turn = turn, deliverables = deliverables))
    }

    /** 每个 Turn 只保留最新一次 workspace/changes 宣告（对齐 Web turn-deliverables 的 changes.seq 覆盖）。 */
    private fun applyWorkspaceChanges(data: JSONObject, seq: Long, time: Long) {
        val turn = currentTurnFor(data)
        if (turn <= 0) return
        ensureTurnHeader(turn, seq, time)
        val existing = rows.indexOfLast { it.kind == ChatRowKind.Changes && it.turn == turn }
        if (existing >= 0) {
            rows.removeAt(existing)
            reindex()
        }
        appendRow(ChatRow(key = "changes:" + turn + ":" + seq, seq = seq, kind = ChatRowKind.Changes, time = time, turn = turn, changesSeq = seq))
    }
}

internal fun parseChatSnapshot(records: JSONArray?, projections: JSONObject?): ChatAccumulator {
    val acc = ChatAccumulator()
    acc.seed(records, projections)
    return acc
}
