package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject

/** 子智能体会话的 durable address；Host 要求 follow/events 带 parentSessionId/childSessionId/mode，普通会话为 kind=session。mode 使用 unknown 以通过校验。 */
internal fun sessionAddressJson(sessionId: String, parentSessionId: String?): JSONObject {
    val id = sessionId.trim()
    val parent = parentSessionId?.trim().orEmpty()
    return if (parent.isNotEmpty()) {
        JSONObject()
            .put("kind", "subagent")
            .put("parentSessionId", parent)
            .put("childSessionId", id)
            .put("mode", "unknown")
    } else {
        JSONObject().put("kind", "session").put("sessionId", id)
    }
}

/** session/follow 原始参数：request.address + activate + assistantStream。 */
internal fun sessionFollowArgsJson(sessionId: String, parentSessionId: String?, activate: Boolean = false): String {
    val request = JSONObject()
        .put("address", sessionAddressJson(sessionId, parentSessionId))
        .put("activate", activate)
        .put("assistantStream", true)
    return JSONObject().put("request", request).toString()
}

/** session/events 原始参数：request.address + beforeSeq/maxMessages；用于子智能体会话加载更早一页。 */
internal fun sessionEventsArgsJson(sessionId: String, parentSessionId: String?, beforeSeq: Long?, maxMessages: Int? = 30): String {
    val request = JSONObject().put("address", sessionAddressJson(sessionId, parentSessionId))
    if (beforeSeq != null) request.put("beforeSeq", beforeSeq)
    if (maxMessages != null) request.put("maxMessages", maxMessages)
    return JSONObject().put("request", request).toString()
}

/** subagents/prompt 请求：子智能体会话只能通过 childSessionId + delivery(queue/steer) 投递，content 仅支持 text/image。 */
internal fun subagentPromptArgsJson(sessionId: String, contentJson: String, mode: String, requestId: String): String {
    if (mode != "queue" && mode != "steer") throw IllegalArgumentException("不支持的消息投递模式：$mode")
    val parts = runCatching { JSONArray(contentJson) }.getOrElse { throw IllegalArgumentException("提示内容格式无效") }
    val allowed = JSONArray()
    for (i in 0 until parts.length()) {
        val part = parts.optJSONObject(i) ?: throw IllegalArgumentException("提示内容格式无效")
        when (part.optString("type")) {
            "text" -> {
                if (part.optString("text").isBlank()) throw IllegalArgumentException("提示内容不能为空")
                allowed.put(part)
            }
            "image" -> allowed.put(part)
            "file" -> throw IllegalArgumentException("子智能体会话暂不支持文件附件")
            else -> throw IllegalArgumentException("子智能体会话不支持该附件类型")
        }
    }
    if (allowed.length() == 0) throw IllegalArgumentException("提示内容不能为空")
    val request = JSONObject()
        .put("requestId", requestId)
        .put("childSessionId", sessionId.trim())
        .put("delivery", mode)
        .put("content", allowed)
    return JSONObject().put("request", request).toString()
}

/** subagents/selectModelByUser 请求：为子智能体会话选择模型（Host session/selectModel 会拒绝 subagent ownership）。 */
internal fun subagentSelectModelArgsJson(sessionId: String, provider: String, model: String, reasoningEffort: String?): String {
    val request = JSONObject()
        .put("childSessionId", sessionId.trim())
        .put("provider", provider.trim())
        .put("model", model.trim())
    if (!reasoningEffort.isNullOrBlank()) request.put("reasoningEffort", reasoningEffort.trim())
    return JSONObject().put("request", request).toString()
}

/** subagents/interruptByUser 参数：按 childSessionId 中断运行中的子智能体（Host 不接受 session/cancel）。 */
internal fun subagentInterruptArgsJson(childSessionId: String): String =
    JSONObject().put("childSessionId", childSessionId.trim()).toString()