package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class NativeChatModelTest {

    private fun rec(type: String, seq: Long, time: Long, data: JSONObject): JSONObject =
        JSONObject().put("type", "event").put("event", JSONObject().put("type", type).put("seq", seq).put("time", time).put("data", data))

    private fun userMsg(sourceKind: String, text: String, extraSource: JSONObject? = null): JSONObject {
        val source = JSONObject().put("kind", sourceKind)
        if (extraSource != null) {
            val keys = extraSource.keys()
            while (keys.hasNext()) { val k = keys.next(); source.put(k, extraSource.opt(k)) }
        }
        return JSONObject().put("source", source).put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
    }

    private fun assistantMsg(turn: Int, step: Int, reasoning: String, text: String, toolCall: Boolean): JSONObject {
        val content = JSONArray()
        if (reasoning.isNotBlank()) content.put(JSONObject().put("type", "reasoning").put("text", reasoning))
        if (toolCall) {
            content.put(JSONObject().put("type", "tool-call").put("id", "c1").put("name", "run_code").put("arguments", "{\"code\":\"x\"}"))
        }
        if (text.isNotBlank()) content.put(JSONObject().put("type", "text").put("text", text))
        return JSONObject()
            .put("turn", turn).put("step", step)
            .put("message", JSONObject().put("content", content))
            .put("usage", JSONObject().put("inputTokens", 10).put("outputTokens", 5).put("totalTokens", 35).put("cacheReadTokens", 20))
    }

    private fun projections(turns: Int = 5, steps: Int = 7, decodeMs: Long = 2000, decodeTokens: Long = 218): JSONObject =
        JSONObject().put("values", JSONObject()
            .put("sessionStats", JSONObject().put("turns", turns).put("steps", steps).put("decodeMs", decodeMs).put("decodeTokens", decodeTokens))
            .put("tokenUsage", JSONObject().put("uncachedInputTokens", 1000).put("outputTokens", 500).put("cacheReadTokens", 9000).put("cacheWriteTokens", 0))
            .put("contextPressure", JSONObject().put("pressureTokens", 12000).put("contextWindow", 100000))
            .put("modelSelection", JSONObject().put("next", JSONObject().put("provider", "commandcode").put("model", "deepseek/deepseek-v4.1-flash")))
            .put("sessionListMetadata", JSONObject().put("lastPromptAt", 1100L)))

    @Test
    fun parsesWebAlignedOrderToolTreeAndTokenBlock() {
        val records = JSONArray()
        records.put(rec("request/header", 1, 900, JSONObject().put("header", JSONObject().put("config", JSONObject().put("provider", "commandcode").put("model", "deepseek/deepseek-v4.1-flash").put("reasoningEffort", "high")))))
        records.put(rec("turn/start", 2, 1000, JSONObject().put("turn", 5)))
        records.put(rec("user/message", 3, 1100, userMsg("user", "hello")))
        records.put(rec("user/message", 4, 1200, userMsg("time-context", "<system-reminder>tick</system-reminder>", JSONObject().put("form", "snapshot").put("sections", JSONArray().put(JSONObject().put("name", "time-context").put("text", "Time sampled"))))))
        records.put(rec("step/start", 5, 1250, JSONObject().put("turn", 5).put("step", 1)))
        records.put(rec("assistant/message", 6, 1300, assistantMsg(5, 1, "Think **hard**\nmore", "", toolCall = true)))
        records.put(rec("tool/call", 7, 1301, JSONObject().put("turn", 5).put("step", 1).put("callId", "c1").put("name", "run_code").put("arguments", JSONObject().put("description", "Check files").put("code", "await tools.bash({description:\"List files\",command:\"ls\"})").toString())))
        records.put(rec("tool/ptc-dispatch-start", 8, 1302, JSONObject().put("rootCallId", "c1").put("parentCallId", "c1").put("subCallId", "c1:ptc:1").put("name", "bash").put("arguments", JSONObject().put("description", "List files").put("command", "ls"))))
        records.put(rec("job/registered", 9, 1303, JSONObject().put("jobId", "job-1")))
        records.put(rec("tool/ptc-dispatch", 10, 1304, JSONObject().put("rootCallId", "c1").put("parentCallId", "c1").put("subCallId", "c1:ptc:1").put("name", "bash").put("arguments", JSONObject().put("description", "List files").put("command", "ls")).put("isError", false).put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "a.txt\nb.txt")))))
        records.put(rec("job/settled", 11, 1305, JSONObject().put("jobId", "job-1")))
        records.put(rec("tool/result", 12, 1306, JSONObject().put("message", JSONObject().put("toolCallId", "c1").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "done"))))))
        records.put(rec("step/end", 13, 1307, JSONObject().put("turn", 5).put("step", 1)))
        records.put(rec("step/start", 14, 1400, JSONObject().put("turn", 5).put("step", 2)))
        records.put(rec("assistant/message", 15, 1500, assistantMsg(5, 2, "Answer", "Here is answer", toolCall = false)))
        records.put(rec("turn/end", 16, 63000, JSONObject().put("turn", 5).put("reason", JSONObject().put("kind", "completed"))))

        val state = parseChatSnapshot(records, projections()).state()
        val rows = state.rows
        assertEquals(listOf(ChatRowKind.User, ChatRowKind.TurnHeader, ChatRowKind.Context, ChatRowKind.Reasoning, ChatRowKind.Tool, ChatRowKind.Reasoning, ChatRowKind.Assistant), rows.map { it.kind })
        val header = rows[1]
        assertTrue(header.turnClosed)
        assertEquals("已完成，用时 1分2秒", turnHeaderLabel(header))
        assertEquals("hello", rows[0].text)
        assertEquals("time-context", rows[2].contextSummary)
        assertEquals("time-context", rows[2].contextSource)
        assertTrue(rows[2].contextBody.contains("Time sampled"))
        assertEquals("Think **hard**\nmore", rows[3].text)
        val tool = rows[4]
        assertEquals("run_code", tool.toolName)
        assertEquals("运行命令", tool.toolTitle)
        assertEquals("Check files", tool.toolSummary)
        assertEquals(1, tool.subCalls.size)
        assertEquals("bash", tool.subCalls[0].name)
        assertEquals("a.txt\nb.txt", tool.subCalls[0].result)
        assertTrue(tool.subCalls[0].done)
        assertEquals("done", tool.toolResult)
        assertTrue(tool.toolDone)
        assertEquals("Here is answer", rows[6].text)
        assertEquals(35L, rows[6].usageTotal)
        assertFalse(rows.any { it.text.contains("[调用") })
        // 基线统计来自 projections
        assertEquals(5, state.stats.turns)
        assertEquals(7, state.stats.steps)
        assertEquals("109", state.stats.tokensPerSecond ?: "")
        assertEquals("10.5K", state.stats.totalLabel)
        assertEquals(90, state.stats.cacheHitPercent)
        assertEquals(12, state.stats.contextPercent)
        assertEquals("commandcode", state.modelProvider)
        assertEquals("deepseek/deepseek-v4.1-flash", state.modelId)
        assertEquals("high", state.modelEffort)
        assertEquals(0, state.backgroundJobs)
        // 轨迹：上下文 + 思考 + run_code 根 + bash 子调用
        assertEquals(listOf(ChatTrajectoryKind.Context, ChatTrajectoryKind.Reasoning, ChatTrajectoryKind.Tool, ChatTrajectoryKind.SubCall, ChatTrajectoryKind.Reasoning), state.trajectory.map { it.kind })
        val rootTraj = state.trajectory.first { it.kind == ChatTrajectoryKind.Tool }
        assertEquals("# run_code", rootTraj.title)
        assertEquals("Check files", rootTraj.detail)
        assertEquals("done", rootTraj.result)
        val subTraj = state.trajectory.first { it.kind == ChatTrajectoryKind.SubCall }
        assertEquals("bash", subTraj.title)
        assertEquals("List files", subTraj.detail)
        assertEquals("a.txt b.txt", subTraj.result)
    }

    @Test
    fun liveEventsIncrementBaselineStatsAndCloseTurn() {
        val acc = parseChatSnapshot(JSONArray(), projections(turns = 10, steps = 20, decodeMs = 10_000, decodeTokens = 1000))
        val base = acc.state().stats
        assertTrue(base.hasContent)
        acc.applyLive(rec("turn/start", 100, 5000, JSONObject().put("turn", 11)))
        acc.applyLive(rec("user/message", 101, 5100, userMsg("user", "next")))
        acc.applyLive(rec("step/start", 102, 5200, JSONObject().put("turn", 11).put("step", 1)))
        acc.applyLive(rec("assistant/message", 103, 7000, assistantMsg(11, 1, "live think", "", toolCall = false)))
        acc.applyLive(rec("step/end", 104, 7100, JSONObject().put("turn", 11).put("step", 1)))
        acc.applyLive(rec("turn/end", 105, 8000, JSONObject().put("turn", 11).put("reason", JSONObject().put("kind", "completed"))))
        val state = acc.state()
        assertEquals(11, state.stats.turns)
        assertEquals(21, state.stats.steps)
        assertEquals(base.uncachedInputTokens + 10, state.stats.uncachedInputTokens)
        assertEquals(base.outputTokens + 5, state.stats.outputTokens)
        assertEquals(base.cacheReadTokens + 20, state.stats.cacheReadTokens)
        assertEquals(5100L, state.lastPromptAt)
        val header = state.rows.first { it.kind == ChatRowKind.TurnHeader }
        assertTrue(header.turnClosed)
        assertEquals("已完成，用时 3秒", turnHeaderLabel(header))
        assertEquals(listOf(ChatRowKind.User, ChatRowKind.TurnHeader, ChatRowKind.Reasoning), state.rows.map { it.kind })
        assertEquals(0, state.backgroundJobs)
    }

    @Test
    fun windowWithoutProjectionsFoldsStatsFromRecords() {
        val records = JSONArray()
        records.put(rec("turn/start", 1, 1000, JSONObject().put("turn", 1)))
        records.put(rec("user/message", 2, 1100, userMsg("user", "hi")))
        records.put(rec("assistant/message", 3, 2000, assistantMsg(1, 1, "r", "answer", toolCall = false)))
        records.put(rec("turn/end", 4, 3000, JSONObject().put("turn", 1).put("reason", JSONObject().put("kind", "completed"))))
        val state = parseChatSnapshot(records, null).state()
        assertEquals(1, state.stats.turns)
        assertEquals(1, state.stats.steps)
        assertEquals(35L, state.stats.totalTokens)
        assertTrue(state.modelId.isBlank())
        assertEquals("已完成，用时 2秒", turnHeaderLabel(state.rows.first { it.kind == ChatRowKind.TurnHeader }))
        assertEquals(1, state.rows.count { it.kind == ChatRowKind.Assistant })
    }

    @Test
    fun turnEndWithoutStartInsertsHeaderAfterUserMessage() {
        val records = JSONArray()
        records.put(rec("user/message", 1, 1000, userMsg("user", "queued")))
        records.put(rec("turn/end", 2, 4000, JSONObject().put("turn", 7).put("reason", JSONObject().put("kind", "aborted"))))
        val state = parseChatSnapshot(records, null).state()
        assertEquals(listOf(ChatRowKind.User, ChatRowKind.TurnHeader), state.rows.map { it.kind })
        assertEquals("已停止", turnHeaderLabel(state.rows[1]))
    }

    @Test
    fun runningTurnStartPrefersTurnStartThenProjectionPromptTime() {
        val acc = parseChatSnapshot(JSONArray(), projections())
        assertEquals(1100L, acc.state().runningTurnStart)
        acc.applyLive(rec("turn/start", 200, 9000, JSONObject().put("turn", 11)))
        assertEquals(9000L, acc.state().runningTurnStart)
    }

    @Test
    fun formatsMatchWebTokensDurationsAndClock() {
        assertEquals("1分2秒", formatRunDuration(62_000))
        assertEquals("0秒", formatRunDuration(500))
        assertEquals("1秒", formatRunDuration(1000))
        assertEquals("2小时3分4秒", formatRunDuration(2 * 3600_000L + 3 * 60_000L + 4_000L))
        assertEquals("517", formatTokenCount(517))
        assertEquals("12.2K", formatTokenCount(12_200))
        assertEquals("41.7K", formatTokenCount(41_700))
        assertEquals("121K", formatTokenCount(121_400))
        assertEquals("1.2M", formatTokenCount(1_200_000))
        assertEquals("923M", formatTokenCount(922_565_259))
        assertEquals("109", formatTokensPerSecond(108.6))
        assertEquals("0.6", formatTokensPerSecond(0.55))
        val zone = ZoneId.systemDefault()
        val time = LocalDateTime.of(2026, 12, 17, 18, 10).atZone(zone).toInstant().toEpochMilli()
        val now = LocalDateTime.of(2026, 12, 18, 22, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals("12月17日 18:10", formatMessageClock(time, now))
        val sameDayNow = LocalDateTime.of(2026, 12, 17, 22, 30).atZone(zone).toInstant().toEpochMilli()
        assertEquals("18:10", formatMessageClock(time, sameDayNow))
    }

    @Test
    fun backgroundJobsTrackedFromRegistrationAndSettlement() {
        val acc = parseChatSnapshot(JSONArray(), null)
        acc.applyLive(rec("job/registered", 1, 100, JSONObject().put("jobId", "j1")))
        acc.applyLive(rec("job/registered", 2, 110, JSONObject().put("jobId", "j2")))
        assertEquals(2, acc.state().backgroundJobs)
        acc.applyLive(rec("job/settled", 3, 120, JSONObject().put("jobId", "j1")))
        assertEquals(1, acc.state().backgroundJobs)
    }
}