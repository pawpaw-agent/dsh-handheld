package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun slashCommandsResolveCanonicalNamesAndLocalizedTokens() {
        val cmds = listOf(
            NativeCommandDescriptor(name = "goal", definitionId = "@deepseek-ai/dsh-command-goal", description = "Set goal", inputHint = "[<objective>|clear]", acceptsAttachments = true),
            NativeCommandDescriptor(name = "plan", definitionId = "@deepseek-ai/dsh-plan-mode", description = "Plan", inputHint = "[off|message]", acceptsAttachments = true),
            NativeCommandDescriptor(name = "feedback", definitionId = "@deepseek-ai/dsh-command-feedback", description = "Feedback", inputHint = "<text>"),
            NativeCommandDescriptor(name = "compact", definitionId = "@deepseek-ai/dsh-command-compact", description = "Compact"),
            NativeCommandDescriptor(name = "permission", definitionId = "@deepseek-ai/dsh-permission-presets", description = "Permission", inputHint = "<preset>"),
            NativeCommandDescriptor(name = "export", definitionId = "@deepseek-ai/dsh-session-log-export", description = "Export"),
            NativeCommandDescriptor(name = "deploy", description = "Deploy something", inputHint = "<env>"),
        )
        // 菜单排序：内置按 web 顺序，自定义在后
        assertEquals(listOf("goal", "plan", "feedback", "compact", "permission", "export", "deploy"), orderedCommandDescriptors(cmds.reversed()).map { it.name })
        assertEquals("目标", chatCommandFace("goal").label)
        assertEquals("导出", chatCommandFace("export").token)
        assertEquals("deploy", chatCommandFace("deploy").label)
        // 中文 token 与英文规范名都能解析，并把参数原样带过去
        assertEquals("/goal 完成界面", chatCommandInvocation("/目标 完成界面", cmds)?.canonicalLine)
        assertEquals("/goal 完成界面", chatCommandInvocation("/goal 完成界面", cmds)?.canonicalLine)
        assertEquals("/plan off", chatCommandInvocation("/计划 off", cmds)?.canonicalLine)
        assertEquals("/feedback 做得不错", chatCommandInvocation("/反馈 做得不错", cmds)?.canonicalLine)
        // 裸 /feedback 打开会话级反馈弹窗；带参数仍走 Host 指令。
        assertTrue(shouldOpenSessionFeedback(chatCommandInvocation("/feedback", cmds)!!))
        assertTrue(shouldOpenSessionFeedback(chatCommandInvocation("/反馈", cmds)!!))
        assertFalse(shouldOpenSessionFeedback(chatCommandInvocation("/feedback 做得不错", cmds)!!))
        assertFalse(shouldOpenSessionFeedback(chatCommandInvocation("/compact", cmds)!!))
        assertEquals("/compact", chatCommandInvocation("/压缩", cmds)?.canonicalLine)
        assertEquals("/permission danger-full-access", chatCommandInvocation("/权限 danger-full-access", cmds)?.canonicalLine)
        assertEquals("/export", chatCommandInvocation("/导出", cmds)?.canonicalLine)
        assertEquals("/deploy prod", chatCommandInvocation("/deploy prod", cmds)?.canonicalLine)
        assertEquals("deploy", chatCommandInvocation("/deploy prod", cmds)?.descriptor?.name)
        assertEquals("/compact", chatCommandInvocation("  /compact", cmds)?.canonicalLine)
        // 未知指令/普通消息/裸斜杠都不算指令（按普通消息发送）
        assertNull(chatCommandInvocation("/unknown thing", cmds))
        assertNull(chatCommandInvocation("普通消息 /compact", cmds))
        assertNull(chatCommandInvocation("/", cmds))
        // 无 input 的指令只接受裸 token；带参数按普通消息（与 web matchEnter 一致）
        assertNull(chatCommandInvocation("/compact extra", cmds))
        assertNull(chatCommandInvocation("/export foo", cmds))
        assertEquals("/compact", chatCommandInvocation("/compact   ", cmds)?.canonicalLine)
        assertEquals("/compact", chatCommandInvocation("/压缩   ", cmds)?.canonicalLine)
        // 自定义指令不接受中文别名撞车
        assertNull(chatCommandInvocation("/目标", listOf(NativeCommandDescriptor(name = "deploy"))))
    }

    @Test
    fun foldsSlashCommandLifecycleIntoCommandRows() {
        val records = JSONArray()
        records.put(rec("command/run", 1, 1000, JSONObject().put("commandId", "cmd-1").put("name", "compact").put("args", "")))
        records.put(rec("command/done", 2, 1800, JSONObject().put("commandId", "cmd-1").put("kind", "success").put("text", "Compacted 12 messages")))
        records.put(rec("command/run", 3, 2000, JSONObject().put("commandId", "cmd-2").put("name", "goal").put("args", " 完成界面")))
        records.put(rec("command/done", 4, 2100, JSONObject().put("commandId", "cmd-2").put("kind", "error").put("text", "目标已暂停")))
        records.put(rec("command/done", 5, 2200, JSONObject().put("commandId", "cmd-3").put("kind", "success").put("text", "only done")))
        val state = parseChatSnapshot(records, null).state()
        val commands = state.rows.filter { it.kind == ChatRowKind.Command }
        assertEquals(3, commands.size)
        assertEquals("cmd-1", commands[0].commandId)
        assertEquals("compact", commands[0].commandName)
        assertTrue(commands[0].commandDone)
        assertTrue(commands[0].commandOk)
        assertEquals("Compacted 12 messages", commands[0].commandText)
        assertEquals("goal", commands[1].commandName)
        assertEquals("完成界面", commands[1].commandArgs)
        assertFalse(commands[1].commandOk)
        assertEquals("目标已暂停", commands[1].commandText)
        assertEquals("cmd-3", commands[2].commandId)
        assertTrue(commands[2].commandDone)
        assertTrue(commands[2].commandOk)
        assertEquals("only done", commands[2].commandText)

        // 实时配对：先 run 后 done 回填同一行，不新增重复行
        val live = parseChatSnapshot(JSONArray(), null)
        live.applyLive(rec("command/run", 10, 3000, JSONObject().put("commandId", "cmd-live").put("name", "feedback").put("args", "good")))
        assertEquals(1, live.state().rows.count { it.kind == ChatRowKind.Command })
        assertFalse(live.state().rows.first { it.kind == ChatRowKind.Command }.commandDone)
        live.applyLive(rec("command/done", 11, 3200, JSONObject().put("commandId", "cmd-live").put("kind", "success").put("text", "ok")))
        val row = live.state().rows.first { it.kind == ChatRowKind.Command }
        assertTrue(row.commandDone)
        assertEquals("ok", row.commandText)
        assertEquals("good", row.commandArgs)
    }

    @Test
    fun userContentParsesFileAttachmentsWithoutPlaceholderText() {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", "see attached"))
            .put(JSONObject().put("type", "image").put("attachment", JSONObject().put("attachmentId", "a1").put("name", "shot.png")))
            .put(JSONObject().put("type", "file").put("attachment", JSONObject().put("attachmentId", "f1").put("name", "report.pdf").put("bytes", 2048)))
        val records = JSONArray().put(
            rec("user/message", 1, 1000, JSONObject().put("source", JSONObject().put("kind", "user")).put("content", content)),
        )
        val row = parseChatSnapshot(records, null).state().rows.single()
        assertEquals("see attached", row.text)
        assertEquals(1, row.images.size)
        assertEquals("shot.png", row.images.single().name)
        assertEquals(listOf(NativeFileAttachment("report.pdf", 2048)), row.files)
        assertFalse(row.text.contains("[文件]"))

        // 旧数据缺 attachment 时回退到 [文件] 占位，不崩溃
        val legacy = JSONArray().put(
            rec("user/message", 2, 1100, JSONObject().put("source", JSONObject().put("kind", "user")).put("content", JSONArray().put(JSONObject().put("type", "file")))),
        )
        assertEquals("[文件]", parseChatSnapshot(legacy, null).state().rows.single().text)
    }

    @Test
    fun attachmentNameAndSizeLabelsMatchWebRules() {
        assertEquals("TXT", fileExtensionLabel("ui-test-file.txt"))
        assertEquals("GZ", fileExtensionLabel("archive.tar.gz"))
        assertEquals("", fileExtensionLabel("README"))
        assertEquals("", fileExtensionLabel(".hidden"))
        assertEquals("0B", formatAttachmentSize(0))
        assertEquals("512B", formatAttachmentSize(512))
        assertEquals("1.0KB", formatAttachmentSize(1024))
        assertEquals("10KB", formatAttachmentSize(10 * 1024))
        assertEquals("1.0MB", formatAttachmentSize(1024L * 1024L))
        assertEquals("1.5GB", formatAttachmentSize(3L * 1024L * 1024L * 512L))
    }

    @Test
    fun turnTailsProjectOneActionsRowPerClosedTurn() {
        fun row(key: String, seq: Long, kind: ChatRowKind, turn: Int, text: String = "", usage: Long? = null, time: Long = 0L, closed: Boolean = false, endTime: Long = 0L, messageId: String = "", endSeq: Long = 0L, reason: String = "") =
            ChatRow(key = key, seq = seq, kind = kind, turn = turn, text = text, usageTotal = usage, time = time, turnClosed = closed, turnEndTime = endTime, turnEndSeq = endSeq, turnReason = reason, messageId = messageId)
        val rows = listOf(
            row("u1", 1, ChatRowKind.User, 1, text = "q1"),
            row("h1", 2, ChatRowKind.TurnHeader, 1, closed = true, endTime = 900, endSeq = 901),
            row("a1", 3, ChatRowKind.Assistant, 1, text = "draft", usage = 10, time = 500, messageId = "m-draft"),
            row("a2", 4, ChatRowKind.Assistant, 1, text = "final", usage = 20, time = 800, messageId = "m-final"),
            // 运行中的 turn 2：不产出 tail，且让 turn 1 的分支不可用（有后续内容）
            row("u2", 5, ChatRowKind.User, 2, text = "q2"),
            row("h2", 6, ChatRowKind.TurnHeader, 2),
        )
        val open = deriveTurnTails(rows)
        assertEquals(setOf("a2"), open.keys)
        val t1 = open.getValue("a2")
        assertEquals(1, t1.turn)
        assertEquals("final", t1.text)
        assertEquals(20L, t1.usageTotal)
        assertEquals(800L, t1.time)
        assertTrue(t1.branchable)
        assertEquals(901L, t1.branchSeq)
        assertEquals("m-final", t1.messageId)

        // 工具行结尾的关闭 Turn：tail 挂在最后一行之后，文本/用量取最后一条 assistant 回复
        val closed = rows.dropLast(2) + listOf(
            row("t1", 7, ChatRowKind.Tool, 1),
            row("h2", 8, ChatRowKind.TurnHeader, 2, closed = true, endTime = 1400, endSeq = 1401),
            row("a3", 9, ChatRowKind.Assistant, 2, text = "answer 2", usage = 30, time = 1300, messageId = "m-2"),
        )
        val tails = deriveTurnTails(closed)
        assertEquals(setOf("t1", "a3"), tails.keys)
        assertEquals("final", tails.getValue("t1").text)
        assertFalse(tails.getValue("t1").branchable)
        assertEquals("answer 2", tails.getValue("a3").text)
        assertEquals(30L, tails.getValue("a3").usageTotal)
        assertTrue(tails.getValue("a3").branchable)
        assertEquals("m-2", tails.getValue("a3").messageId)
    }

    @Test
    fun branchAvailabilityMatchesWebTurnTailRules() {
        fun row(key: String, seq: Long, kind: ChatRowKind, turn: Int, text: String = "", closed: Boolean = false, endSeq: Long = 0L, reason: String = "") =
            ChatRow(key = key, seq = seq, kind = kind, turn = turn, text = text, turnClosed = closed, turnEndSeq = endSeq, turnReason = reason)
        val rows = listOf(
            row("h1", 1, ChatRowKind.TurnHeader, 1, closed = true, endSeq = 20),
            row("a1", 2, ChatRowKind.Assistant, 1, text = "old answer"),
            // 交付物/改动卡片是 tail 扩展，不阻断历史 Turn 的分支。
            row("d1", 3, ChatRowKind.Deliverables, 1),
            row("c1", 4, ChatRowKind.Changes, 1),
            row("h2", 5, ChatRowKind.TurnHeader, 2, closed = true, endSeq = 40, reason = "error"),
            row("a2", 6, ChatRowKind.Assistant, 2, text = "errored answer"),
            row("h3", 7, ChatRowKind.TurnHeader, 3, closed = true, endSeq = 60),
            row("a3", 8, ChatRowKind.Assistant, 3, text = "answer with later tool"),
            row("t3", 9, ChatRowKind.Tool, 3),
            row("h4", 10, ChatRowKind.TurnHeader, 4, closed = true, endSeq = 80),
            row("t4", 11, ChatRowKind.Tool, 4),
        )
        val tails = deriveTurnTails(rows)
        // turn1 锚点是最后一个 tail 扩展行 d?/c?，但内容以 a1 结尾，可分支且使用 turn/end seq。
        val first = tails.values.first { it.turn == 1 }
        assertTrue(first.branchable)
        assertEquals(20L, first.branchSeq)
        // error 结束的 Turn 不可分支（对齐 Web：error 的 turn/end 也算后续内容）。
        assertFalse(tails.values.first { it.turn == 2 }.branchable)
        // 最终回复之后还有 tool 调用时不可分支。
        assertFalse(tails.values.first { it.turn == 3 }.branchable)
        // 没有助手文本回复的 Turn 不可分支。
        assertFalse(tails.values.first { it.turn == 4 }.branchable)
    }

    @Test
    fun buildsAskQuestionToolSummary() {
        val args = org.json.JSONObject().put("questions", org.json.JSONArray().put(org.json.JSONObject().put("id", "q1").put("question", "选择颜色"))).toString()
        assertEquals("选择颜色", toolSummaryBase("ask_user_question", args))
        assertEquals("fallback", toolSummaryBase("ask_user_question", org.json.JSONObject().put("description", "fallback").toString()))
        assertEquals("", toolSummaryBase("ask_user_question", org.json.JSONObject().toString()))
    }

    @Test
    fun parsesPlanModeProjection() {
        val active = parseChatSnapshot(null, org.json.JSONObject("""{"values":{"plan":{"active":true,"pending":false}}}""")).state()
        org.junit.Assert.assertTrue(active.planModeActive)
        org.junit.Assert.assertFalse(active.planModePending)
        val pending = parseChatSnapshot(null, org.json.JSONObject("""{"values":{"plan":{"active":false,"pending":true}}}""")).state()
        org.junit.Assert.assertFalse(pending.planModeActive)
        org.junit.Assert.assertTrue(pending.planModePending)
        val absent = parseChatSnapshot(null, org.json.JSONObject()).state()
        org.junit.Assert.assertFalse(absent.planModeActive)
        org.junit.Assert.assertFalse(absent.planModePending)
        val direct = org.json.JSONObject("""{"plan":{"active":true,"pending":true}}""")
        val acc = ChatAccumulator()
        acc.applyProjections(direct)
        org.junit.Assert.assertTrue(acc.state().planModeActive)
        org.junit.Assert.assertTrue(acc.state().planModePending)
    }

    @Test
    fun buildsSkillToolTitleSummary() {
        assertEquals("加载技能", toolTitleLabel("skill"))
        assertEquals("dsh-doc", toolSummaryBase("skill", org.json.JSONObject().put("name", "dsh-doc").put("extra", "x").toString()))
        assertEquals("fallback", toolSummaryBase("skill", org.json.JSONObject().put("description", "fallback").toString()))
        assertEquals("", toolSummaryBase("skill", org.json.JSONObject().toString()))
    }

    @Test
    fun buildsPlanToolTitleSummaryAndHeading() {
        assertEquals("提交计划", toolTitleLabel("exit_plan_mode"))
        val args = org.json.JSONObject().put("plan", "# 对齐 Web 计划\n\n- 步骤一").toString()
        assertEquals("对齐 Web 计划", toolSummaryBase("exit_plan_mode", args))
        assertEquals("对齐 Web 计划", planMarkdownTitle("# 对齐 Web 计划\n\n正文"))
        assertEquals("Sub Title", planMarkdownTitle("\n  ## Sub Title  \n正文"))
        assertEquals("plain first line", planMarkdownTitle("\nplain first line\nsecond"))
        assertEquals("计划", planMarkdownTitle(""))
    }

    @Test
    fun toolLabelsMatchWebDirectAndActivityTitles() {
        assertEquals("读取", toolTitleLabel("read"))
        assertEquals("读取图片", toolTitleLabel("read_image"))
        assertEquals("写入", toolTitleLabel("write"))
        assertEquals("编辑", toolTitleLabel("edit"))
        assertEquals("编辑", toolTitleLabel("apply_patch"))
        assertEquals("搜索文件内容", toolTitleLabel("grep"))
        assertEquals("查找文件", toolTitleLabel("glob"))
        assertEquals("网页搜索", toolTitleLabel("web_search"))
        assertEquals("网页获取", toolTitleLabel("web_fetch"))
        assertEquals("运行命令", toolTitleLabel("bash"))
        assertEquals("更新任务清单", toolTitleLabel("todo_write"))
        assertEquals("提问", toolTitleLabel("ask_user_question"))
        assertEquals("工具调用", toolTitleLabel("custom_unknown_tool"))
        assertEquals("工具调用", toolTitleLabel(""))

        assertEquals("读取文件", toolActivityLabel("read"))
        assertEquals("读取文件", toolActivityLabel("read_image"))
        assertEquals("查找文本", toolActivityLabel("grep"))
        assertEquals("编辑文件", toolActivityLabel("write"))
        assertEquals("运行命令", toolActivityLabel("bash"))
        assertEquals("联网", toolActivityLabel("web_search"))
        assertEquals("联网", toolActivityLabel("web_fetch"))
        assertEquals("子智能体", toolActivityLabel("subagent"))
        assertEquals("计划", toolActivityLabel("todo_write"))
        assertEquals("提问", toolActivityLabel("ask_user_question"))
        assertEquals("管理任务", toolActivityLabel("job_list"))
        assertEquals("读取会话", toolActivityLabel("session_search"))
        assertEquals(null, toolActivityLabel("custom_unknown_tool"))
    }

    @Test
    fun toolProgramTitlesUseSharedActivityOrGenericFallback() {
        val args = """{"description":"Do thing"}"""
        val read = ChatSubCall(callId = "1", name = "read", argsJson = """{"file_path":"a.txt"}""")
        val readImage = ChatSubCall(callId = "2", name = "read_image", argsJson = """{"file_path":"b.png"}""")
        val write = ChatSubCall(callId = "3", name = "write", argsJson = """{"file_path":"c.txt"}""")
        val edit = ChatSubCall(callId = "4", name = "edit", argsJson = """{"file_path":"d.txt"}""")
        val bash = ChatSubCall(callId = "5", name = "bash", argsJson = """{"command":"ls"}""")
        val unknown = ChatSubCall(callId = "6", name = "custom_unknown_tool")

        assertEquals("读取文件", chatToolTitle("run_code", args, listOf(read, readImage)))
        assertEquals("编辑文件", chatToolTitle("run_code", args, listOf(write, edit)))
        assertEquals("运行命令", chatToolTitle("run_code", args, listOf(bash)))
        assertEquals("工具调用", chatToolTitle("run_code", args, listOf(read, write)))
        // 有一个子调用没有活动归属时整体降级为通用「工具调用」
        assertEquals("工具调用", chatToolTitle("run_code", args, listOf(bash, unknown)))
        // 无子调用的 run_code 用描述做标题（web ProgramCallRow）
        assertEquals("Do thing", chatToolTitle("run_code", args, emptyList()))
        assertEquals("", chatToolSummary("run_code", args, emptyList()))
        assertEquals("Do thing", chatToolSummary("run_code", args, listOf(bash)))

        // 未知直接工具：通用标题 + 摘要前带 wire 工具名
        assertEquals("工具调用", chatToolTitle("my_tool", args, emptyList()))
        assertEquals("my_tool · Do thing", chatToolSummary("my_tool", args, emptyList()))
        assertEquals("读取", chatToolTitle("read", """{"file_path":"a.txt"}""", emptyList()))
    }

    @Test
    fun toolSummariesFollowWebVariantSummaryKeys() {
        assertEquals("foo/bar.txt", toolSummaryBase("read", """{"file_path":"foo/bar.txt","description":"Read"}"""))
        assertEquals("Read", toolSummaryBase("read", """{"description":"Read"}"""))
        assertEquals("https://example.com/x", toolSummaryBase("web_fetch", """{"url":"https://example.com/x","description":"Fetch"}"""))
        assertEquals("Run tests", toolSummaryBase("bash", """{"description":"Run tests","command":"ls"}"""))
        assertEquals("ls", toolSummaryBase("bash", """{"command":"ls"}"""))
        assertEquals("alpha, beta", toolSummaryBase("web_search", """{"queries":["alpha","beta"]}"""))
        assertEquals("*.kt", toolSummaryBase("glob", """{"pattern":"*.kt"}"""))
        assertEquals("needle", toolSummaryBase("grep", """{"query":"needle"}"""))
        assertEquals("src/Main.kt", toolSummaryBase("write", """{"file_path":"src/Main.kt","content":"x"}"""))
        assertEquals("src/Main.kt", toolSummaryBase("edit", """{"path":"src/Main.kt"}"""))
        assertEquals("a.kt → b.kt", toolSummaryBase("apply_patch", """{"patch":"*** Update File: a.kt\n*** Move to: b.kt"}"""))
        assertEquals("foo/bar.txt", toolSummaryPath("read", """{"file_path":"foo/bar.txt"}"""))
        assertEquals(null, toolSummaryPath("web_fetch", """{"url":"https://example.com"}"""))
        assertEquals("https://example.com", toolSummaryUrl("web_fetch", """{"url":"https://example.com"}"""))
    }

    @Test
    fun toolPathDisplayRelativizesWorkspaceAndAbbreviatesHome() {
        val cwd = "/home/xsj/Documents/ws"
        val home = "/home/xsj"
        assertEquals("~/a.txt", displayToolPath("/home/xsj/a.txt", cwd, home))
        assertEquals("sub/a.txt", displayToolPath("/home/xsj/Documents/ws/sub/a.txt", cwd, home))
        assertEquals("/tmp/a.txt", displayToolPath("/tmp/a.txt", cwd, home))
        assertEquals("~", displayToolPath("/home/xsj/", cwd, home))
        assertEquals("~/a.txt", displayToolPath("~/a.txt", cwd, home))
        assertEquals("C:\\work\\a.txt", displayToolPath("C:\\work\\a.txt", cwd, home))
        assertEquals("/home/xsj/a.txt", resolveToolPath("~/a.txt", cwd, home))
        assertEquals(cwd + "/rel.txt", resolveToolPath("rel.txt", cwd, home))
        assertEquals("/abs/x", resolveToolPath("/abs/x", cwd, home))
        assertEquals("/home/xsj/a.txt", resolveToolPath("/home/xsj/a.txt", cwd, home))
    }

    @Test
    fun toolContentSizeSuffixAndReadEnvelopeMatchWeb() {
        assertEquals(null, toolContentSizeSuffix("read", """{"file_path":"x"}"""))
        assertEquals("2KB", toolContentSizeSuffix("write", """{"file_path":"x","content":"""" + "a".repeat(2048) + """"}"""))
        assertEquals("0KB", toolContentSizeSuffix("edit", """{"file_path":"x","old_string":""}"""))
        assertEquals("1KB", toolContentSizeSuffix("edit", """{"file_path":"x","old_string":"""" + "a".repeat(512) + """","new_string":"""" + "b".repeat(512) + """"}"""))
        assertEquals(null, toolContentSizeSuffix("edit", """{"file_path":"x"}"""))
        assertEquals("hello\nline two", toolReadContent("<path>p</path>\n<type>file</type>\n<content>\nhello\nline two\n</content>"))
        assertEquals("plain", toolReadContent("plain"))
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

    @Test
    fun formatsExactTokenCountsAndCacheHitPercent() {
        assertEquals("0", formatExactTokenCount(0))
        assertEquals("0", formatExactTokenCount(-5))
        assertEquals("999", formatExactTokenCount(999))
        assertEquals("1,000", formatExactTokenCount(1000))
        assertEquals("12,345", formatExactTokenCount(12345))
        assertEquals("123,456", formatExactTokenCount(123456))
        assertEquals("1,234,567", formatExactTokenCount(1234567))
        assertEquals("33.3%", formatCacheHitPercent(1, 3))
        assertEquals("100.0%", formatCacheHitPercent(2, 2))
        assertEquals("100.0%", formatCacheHitPercent(10, 5))
        assertEquals("0.0%", formatCacheHitPercent(0, 5))
        assertNull(formatCacheHitPercent(-1, 5))
        assertNull(formatCacheHitPercent(0, 0))
        assertNull(formatCacheHitPercent(5, -2))
    }
}