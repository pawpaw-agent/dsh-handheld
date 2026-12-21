package com.dshhandheld.app

import org.json.JSONObject

/*
 * 会话 Goal（长期目标）远程模型：
 * goals/get + goals/edit|pause|resume|clear 的 envelope 解析、阶段文案与错误映射。
 * 对齐 Web dsh-client-ui-goal 的 GoalBar：仅显示 active/paused/blocked；complete 隐藏。
 */

internal data class NativeGoalView(
    val id: String,
    val revision: Long,
    val objective: String,
    val phase: String,
    val maxGoalRounds: Int,
    val roundsStarted: Int,
    val blockedCode: String,
    val blockedMessage: String,
    val activation: String,
    val createdAt: Long,
    val updatedAt: Long,
)

internal data class GoalGetOutcome(
    val ok: Boolean,
    val goal: NativeGoalView? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

internal data class GoalMutationOutcome(
    val ok: Boolean,
    val goal: NativeGoalView? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

private val KNOWN_GOAL_PHASES = setOf("active", "paused", "blocked", "complete")

internal fun parseGoalView(obj: JSONObject?): NativeGoalView? {
    if (obj == null) return null
    val id = obj.optString("id").trim()
    val phase = obj.optString("phase").trim()
    val revision = obj.optLong("revision", 0L)
    if (id.isEmpty() || phase !in KNOWN_GOAL_PHASES || revision <= 0L) return null
    val blocker = obj.optJSONObject("blockedReason")
    return NativeGoalView(
        id = id,
        revision = revision,
        objective = obj.optString("objective"),
        phase = phase,
        maxGoalRounds = obj.optInt("maxGoalRounds", 0),
        roundsStarted = obj.optInt("roundsStarted", 0),
        blockedCode = blocker?.optString("code").orEmpty(),
        blockedMessage = blocker?.optString("message").orEmpty(),
        activation = obj.optString("activation").trim(),
        createdAt = obj.optLong("createdAt", 0L),
        updatedAt = obj.optLong("updatedAt", 0L),
    )
}

/** 解析 goals/get：成功但没有 value（尚未创建或已清除）返回 ok=true, goal=null。 */
internal fun parseGoalGetEnvelope(raw: String?): GoalGetOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return GoalGetOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (!envelope.optBoolean("ok", false)) {
        val error = envelope.optJSONObject("error")
        return GoalGetOutcome(
            false,
            errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
        )
    }
    val value = envelope.opt("value")
    if (value == null || value == JSONObject.NULL) return GoalGetOutcome(true, goal = null)
    val obj = value as? JSONObject ?: return GoalGetOutcome(true, goal = null)
    return GoalGetOutcome(true, goal = parseGoalView(obj))
}

/** 解析 goals/edit|pause|resume|clear：成功时 edit/pause/resume 带回 GoalView，clear 仅回 GoalRef。 */
internal fun parseGoalMutationEnvelope(raw: String?): GoalMutationOutcome {
    val envelope = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
        ?: return GoalMutationOutcome(false, errorCode = "invalid", errorMessage = "响应无法解析")
    if (envelope.optBoolean("ok", false)) {
        return GoalMutationOutcome(true, goal = parseGoalView(envelope.optJSONObject("value")))
    }
    val error = envelope.optJSONObject("error")
    return GoalMutationOutcome(
        false,
        errorCode = error?.optString("code")?.takeIf { it.isNotBlank() } ?: "unknown",
        errorMessage = error?.optString("message")?.takeIf { it.isNotBlank() },
    )
}

internal fun goalPhaseLabel(goal: NativeGoalView?): String? = when (goal?.phase) {
    "active" -> if (goal.activation == "disarmed") "待继续的目标" else "进行中的目标"
    "paused" -> "已暂停的目标"
    "blocked" -> "受阻的目标"
    else -> null
}

internal fun goalCanPause(goal: NativeGoalView?): Boolean =
    goal != null && goal.phase == "active" && goal.activation == "armed"

internal fun goalCanResume(goal: NativeGoalView?): Boolean =
    goal != null && (goal.phase == "paused" || goal.phase == "blocked" || (goal.phase == "active" && goal.activation == "disarmed"))

/** 轮次上限输入校验：允许留空（使用/保持默认）；非空必须为不小于 1 的整数。 */
internal fun goalMaxRoundsInputError(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val value = text.toIntOrNull()
    return if (value != null && value >= 1) null else "轮次上限需为不小于 1 的整数。"
}

/** 解析轮次上限输入；空白返回 null（Host 默认或保持当前），非法输入在调用前已由 goalMaxRoundsInputError 拦截。 */
internal fun parseGoalMaxRoundsInput(raw: String): Int? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    return text.toIntOrNull()?.takeIf { it >= 1 }
}

/** 进行中/暂停/受阻目标都可标记完成并停止续跑；已完成目标不再提供。 */
internal fun goalCanComplete(goal: NativeGoalView?): Boolean =
    goal != null && goal.phase != "complete" && goalPhaseLabel(goal) != null

internal fun goalRoundLabel(goal: NativeGoalView?): String {
    if (goal == null) return ""
    val started = goal.roundsStarted.coerceAtLeast(0)
    return if (goal.maxGoalRounds > 0) "第 $started / ${goal.maxGoalRounds} 轮" else "第 $started 轮"
}

internal fun goalErrorMessage(code: String?, message: String?): String {
    val upper = code.orEmpty().uppercase()
    val raw = message?.trim().orEmpty()
    return when {
        upper.contains("STALE") -> "目标已更新，请刷新后重试。"
        upper.contains("NOT_FOUND") || upper.contains("NO_GOAL") || raw.contains("no current goal") ->
            "目标不存在或已清除，请刷新后重试。"
        upper.contains("ALREADY_EXISTS") -> "当前会话已有未完成目标，请编辑、暂停或清除后再创建。"
        upper.contains("INVALID_OBJECTIVE") -> "目标内容不能为空。"
        upper.contains("INVALID_MAX_ROUNDS") -> "轮次上限无效，请填写正整数。"
        upper.contains("INVALID_EDIT") -> "请至少修改目标内容或轮次上限。"
        upper.contains("INVALID_TRANSITION") -> "当前目标状态不支持此操作，请刷新后重试。"
        upper.contains("AGENT_NOT_LIVE") -> "当前会话的智能体未在运行，暂时无法修改目标。"
        upper.contains("STATE_CORRUPT") -> "目标状态损坏，无法读取或修改。"
        upper.contains("INVALID_BLOCK_REASON") -> "阻塞原因不能为空。"
        raw.isNotEmpty() -> if (code.isNullOrBlank()) "目标操作失败：$raw" else "目标操作失败：$raw（$code）"
        else -> "目标操作失败，请稍后重试。"
    }
}
