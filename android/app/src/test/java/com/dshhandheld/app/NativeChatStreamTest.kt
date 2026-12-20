package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 流式响应对齐 web：follow snapshot baseline、assistant-stream 帧、durable 结算与行映射。 */
class NativeChatStreamTest {
    private fun chunkDelta(type: String, index: Int, text: String): JSONObject =
        JSONObject().put("type", type).put("index", index).put("text", text)

    private fun toolDelta(index: Int, id: String, name: String?, args: String): JSONObject =
        JSONObject().put("type", "tool-call-delta").put("index", index).put("id", id)
            .put("argumentsDelta", args)
            .apply { if (name != null) put("name", name) }

    private fun blockEnd(index: Int, block: JSONObject): JSONObject =
        JSONObject().put("type", "block-end").put("index", index).put("block", block)

    private fun frameStart(attemptId: String, revision: Int, turn: Int = 1, step: Int = 1): JSONObject =
        JSONObject().put("type", "start").put("attemptId", attemptId).put("revision", revision)
            .put("startedAfterSeq", 1).put("turn", turn).put("step", step)

    private fun frameChunk(attemptId: String, revision: Int, index: Int, chunk: JSONObject): JSONObject =
        JSONObject().put("type", "chunk").put("attemptId", attemptId).put("revision", revision)
            .put("index", index).put("time", 1000 + index).put("chunk", chunk)

    private fun frameEnd(attemptId: String, revision: Int, index: Int, kind: String, eventType: String = ""): JSONObject {
        val outcome = JSONObject().put("kind", kind)
        if (eventType.isNotEmpty()) outcome.put("eventType", eventType).put("seq", 99)
        return JSONObject().put("type", "end").put("attemptId", attemptId).put("revision", revision)
            .put("index", index).put("outcome", outcome)
    }

    private fun liveEvent(seq: Long, type: String, data: JSONObject): JSONObject =
        JSONObject().put("type", "event").put(
            "event",
            JSONObject().put("seq", seq).put("time", 5000 + seq).put("type", type).put("data", data),
        )

    private fun durableAssistantMessage(seq: Long, turn: Int = 1, step: Int = 1, text: String = "Hello world!"): JSONObject {
        val message = JSONObject().put("role", "assistant").put(
            "content",
            JSONArray()
                .put(JSONObject().put("type", "reasoning").put("text", "thinking hard"))
                .put(JSONObject().put("type", "text").put("text", text)),
        )
        val data = JSONObject().put("turn", turn).put("step", step).put("message", message)
            .put("usage", JSONObject().put("inputTokens", 10).put("outputTokens", 5))
            .put("stream", JSONArray())
        return liveEvent(seq, "assistant/message", data)
    }

    @Test
    fun baselineReconstructsCompressedAttemptAndContinuesLive() {
        val baseline = JSONObject().put("revision", 3).put(
            "activeAttempt",
            JSONObject()
                .put("attemptId", "a1")
                .put("startedAfterSeq", 5)
                .put("turn", 1)
                .put("step", 1)
                .put("nextIndex", 7)
                .put(
                    "stream",
                    JSONArray()
                        .put(JSONObject().put("type", "chunk").put("chunk", JSONObject().put("type", "block-start").put("index", 0).put("blockType", "reasoning")))
                        .put(
                            JSONObject().put("type", "reasoning-chunks").put("index", 0).put("time0", 1)
                                .put("dt", JSONArray().put(1)).put("texts", JSONArray().put("think ").put("more")),
                        )
                        .put(
                            JSONObject().put("type", "tool-call-chunks").put("index", 1).put("time0", 2)
                                .put("dt", JSONArray().put(1)).put("id", "call1").put("name", "run_code")
                                .put("args", JSONArray().put("{").put("\"code\"")),
                        )
                        .put(
                            JSONObject().put("type", "text-chunks").put("index", 2).put("time0", 3)
                                .put("dt", JSONArray().put(1)).put("texts", JSONArray().put("hel").put("lo")),
                        ),
                ),
        )
        val acc = ChatAccumulator()
        acc.applyAssistantBaseline(baseline)
        val state = acc.state()
        assertNotNull(state.streaming)
        assertEquals("a1", state.streaming!!.attemptId)
        val blocks = state.streaming!!.blocks
        assertEquals(listOf("reasoning", "tool", "text"), blocks.map { it.kind })
        assertEquals(listOf(0, 1, 2), blocks.map { it.index })
        assertEquals("think more", blocks[0].text)
        assertEquals("run_code", blocks[1].toolName)
        assertEquals("{\"code\"", blocks[1].toolArgs)
        assertEquals("hello", blocks[2].text)

        val rows = streamingChatRows(state.streaming)
        assertEquals(listOf(ChatRowKind.Reasoning, ChatRowKind.Tool, ChatRowKind.Assistant), rows.map { it.kind })
        assertEquals(listOf("stream:a1:r:0", "stream:a1:t:1", "stream:a1:a:2"), rows.map { it.key })
        assertEquals("run_code", rows[1].toolName)
        assertEquals("hello", rows[2].text)

        // baseline revision=3 -> 下一帧必须是 revision=4；index 8 缺口触发 rebaseline，随后 index 7 正常续流。
        assertTrue(acc.applyAssistantFrame(frameChunk("a1", 4, 8, chunkDelta("text-delta", 2, "!"))))
        assertEquals("hello", acc.state().streaming!!.blocks.last().text)
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 5, 7, chunkDelta("text-delta", 2, "!"))))
        assertEquals("hello!", acc.state().streaming!!.blocks.last().text)
        assertFalse(acc.state().streaming!!.settled)
    }

    @Test
    fun liveFramesStreamBlocksOrderedByIndexAndSettleOnDurableMessage() {
        val acc = ChatAccumulator()
        // 未收到 start 前的 chunk 忽略（但仍消耗 revision）。
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 1, 0, chunkDelta("text-delta", 0, "ignored"))))
        assertNull(acc.state().streaming)

        assertFalse(acc.applyAssistantFrame(frameStart("a1", 2)))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 3, 0, chunkDelta("reasoning-delta", 0, "thinking "))))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 4, 1, chunkDelta("reasoning-delta", 0, "hard"))))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 5, 2, toolDelta(1, "call1", "run_code", "{"))))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 6, 3, toolDelta(1, "call1", null, "\"code\""))))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 7, 4, chunkDelta("text-delta", 2, "Hello "))))
        assertFalse(acc.applyAssistantFrame(frameChunk("bad-attempt", 8, 5, chunkDelta("text-delta", 2, "ignored"))))
        // revision 连续但 chunk index 缺口 -> rebaseline 信号，不吞掉旧状态。
        assertTrue(acc.applyAssistantFrame(frameChunk("a1", 9, 6, chunkDelta("text-delta", 2, "gap"))))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 10, 5, chunkDelta("text-delta", 2, "world"))))

        val stream = acc.state().streaming!!
        assertEquals(listOf("reasoning", "tool", "text"), stream.blocks.map { it.kind })
        assertEquals("thinking hard", stream.blocks[0].text)
        assertEquals("run_code", stream.blocks[1].toolName)
        assertEquals("{\"code\"", stream.blocks[1].toolArgs)
        assertEquals("Hello world", stream.blocks[2].text)
        assertEquals(
            listOf(ChatRowKind.Reasoning, ChatRowKind.Tool, ChatRowKind.Assistant),
            streamingChatRows(stream).map { it.kind },
        )

        assertFalse(acc.applyAssistantFrame(frameEnd("a1", 11, 6, "committed", "assistant/message")))
        val settled = acc.state().streaming
        assertNotNull(settled)
        assertTrue(settled!!.settled)
        assertEquals("Hello world", settled.blocks.last().text)

        // end 后迟到的 chunk 忽略，不影响 retained。
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 12, 6, chunkDelta("text-delta", 2, "late"))))
        assertEquals("Hello world", acc.state().streaming!!.blocks.last().text)

        acc.applyLive(durableAssistantMessage(99, turn = 1, step = 1))
        val state = acc.state()
        assertNull(state.streaming)
        assertTrue(state.rows.any { it.kind == ChatRowKind.Reasoning && it.text == "thinking hard" })
        assertTrue(state.rows.any { it.kind == ChatRowKind.Assistant && it.text == "Hello world!" })
    }

    @Test
    fun realHostOrderDurableBeforeEndDoesNotDuplicate() {
        // Host 先 append durable assistant/message，再发 end 帧（ClientAssistantStream 的 settlement 语义）。
        val acc = ChatAccumulator()
        assertFalse(acc.applyAssistantFrame(frameStart("a1", 1)))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 2, 0, chunkDelta("text-delta", 0, "streaming text"))))
        assertNotNull(acc.state().streaming)
        acc.applyLive(durableAssistantMessage(50, turn = 1, step = 1, text = "Durable text"))
        assertNull(acc.state().streaming)
        // end 帧后到；只消耗 revision，不再保留 transient。
        assertFalse(acc.applyAssistantFrame(frameEnd("a1", 3, 1, "committed", "assistant/message")))
        val state = acc.state()
        assertNull(state.streaming)
        assertEquals(1, state.rows.count { it.kind == ChatRowKind.Assistant })
        assertEquals("Durable text", state.rows.single { it.kind == ChatRowKind.Assistant }.text)
    }

    @Test
    fun abandonedOrNonMessageSettlementClearsStreaming() {
        val acc = ChatAccumulator()
        assertFalse(acc.applyAssistantFrame(frameStart("a1", 1)))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 2, 0, chunkDelta("text-delta", 0, "partial"))))
        assertFalse(acc.applyAssistantFrame(frameEnd("a1", 3, 1, "abandoned")))
        assertNull(acc.state().streaming)

        assertFalse(acc.applyAssistantFrame(frameStart("a2", 4)))
        assertFalse(acc.applyAssistantFrame(frameChunk("a2", 5, 0, chunkDelta("text-delta", 0, "partial2"))))
        assertFalse(acc.applyAssistantFrame(frameEnd("a2", 6, 1, "committed", "assistant/attempt")))
        assertNull(acc.state().streaming)
    }

    @Test
    fun revisionAndStartAnomaliesRequestRebaseline() {
        val acc = ChatAccumulator()
        assertFalse(acc.applyAssistantFrame(frameStart("a1", 1)))
        // 跳 revision（应为 2）直接要求 rebaseline，chunk 不应用。
        assertTrue(acc.applyAssistantFrame(frameChunk("a1", 3, 0, chunkDelta("text-delta", 0, "lost"))))
        assertNull(acc.state().streaming!!.blocks.firstOrNull())
        // 同 attempt 重复 start 忽略（revision 仍须连续：2）。
        assertFalse(acc.applyAssistantFrame(frameStart("a1", 2)))
        // 活跃流中出现另一 attempt 的 start（旧 end 丢失）要求 rebaseline。
        assertTrue(acc.applyAssistantFrame(frameStart("a2", 3)))

        // end index 不匹配同样要求 rebaseline，并清空半截流。
        val acc2 = ChatAccumulator()
        assertFalse(acc2.applyAssistantFrame(frameStart("b1", 1)))
        assertFalse(acc2.applyAssistantFrame(frameChunk("b1", 2, 0, chunkDelta("text-delta", 0, "half"))))
        assertTrue(acc2.applyAssistantFrame(frameEnd("b1", 3, 2, "committed", "assistant/message")))
        assertNull(acc2.state().streaming)
    }

    @Test
    fun durableAttemptAndTurnEventsClearStreaming() {
        val acc = ChatAccumulator()
        assertFalse(acc.applyAssistantFrame(frameStart("a1", 1, turn = 1, step = 1)))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 2, 0, chunkDelta("text-delta", 0, "open"))))
        acc.applyLive(
            liveEvent(10, "assistant/attempt", JSONObject().put("turn", 1).put("step", 1).put("stream", JSONArray())),
        )
        assertNull(acc.state().streaming)

        // 新的 attempt 继续流式；turn/end 兜底清理，避免幽灵气泡。
        assertFalse(acc.applyAssistantFrame(frameStart("a2", 3, turn = 1, step = 2)))
        assertFalse(acc.applyAssistantFrame(frameChunk("a2", 4, 0, chunkDelta("text-delta", 0, "again"))))
        assertNotNull(acc.state().streaming)
        acc.applyLive(
            liveEvent(
                11,
                "turn/end",
                JSONObject().put("turn", 1).put("reason", JSONObject().put("kind", "completed")),
            ),
        )
        assertNull(acc.state().streaming)
    }

    @Test
    fun snapshotBaselineReplacesPreviousStreamingAndStreamingRowsSkipBlankBlocks() {
        val acc = ChatAccumulator()
        assertFalse(acc.applyAssistantFrame(frameStart("old", 1)))
        assertFalse(acc.applyAssistantFrame(frameChunk("old", 2, 0, chunkDelta("text-delta", 0, "stale"))))
        // 活跃流已有 attempt：新 attempt 的 start 要求 rebaseline，不能替换旧流。
        assertTrue(acc.applyAssistantFrame(frameStart("never", 3)))
        assertEquals("old", acc.state().streaming!!.attemptId)

        acc.applyAssistantBaseline(
            JSONObject().put("revision", 2).put(
                "activeAttempt",
                JSONObject().put("attemptId", "fresh").put("turn", 2).put("step", 3)
                    .put("nextIndex", 2)
                    .put(
                        "stream",
                        JSONArray()
                            .put(JSONObject().put("type", "text-chunks").put("index", 0).put("texts", JSONArray().put("   ")))
                            .put(JSONObject().put("type", "reasoning-chunks").put("index", 1).put("texts", JSONArray().put("why"))),
                    ),
            ),
        )
        val stream = acc.state().streaming!!
        assertEquals("fresh", stream.attemptId)
        assertEquals(2, stream.turn)
        assertEquals(listOf("reasoning"), stream.blocks.map { it.kind })
        assertEquals(1, stream.blocks.single().index)
        assertEquals(listOf("stream:fresh:r:1"), streamingChatRows(stream).map { it.key })
        assertTrue(streamingChatRows(stream).none { it.kind == ChatRowKind.Assistant })

        acc.applyAssistantBaseline(null)
        assertNull(acc.state().streaming)
    }

    @Test
    fun blockEndOnlyAdapterAndAuthoritativeReplacement() {
        val acc = ChatAccumulator()
        assertFalse(acc.applyAssistantFrame(frameStart("a1", 1)))
        // 只发 block-end（无 delta）也要显示。
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 2, 0, blockEnd(0, JSONObject().put("type", "text").put("text", "alpha")))))
        assertEquals("alpha", acc.state().streaming!!.blocks.single().text)
        // 之后有 delta，再以 block-end 权威文本覆盖。
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 3, 1, chunkDelta("text-delta", 0, " beta"))))
        assertEquals("alpha beta", acc.state().streaming!!.blocks.single().text)
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 4, 2, blockEnd(0, JSONObject().put("type", "text").put("text", "FINAL")))))
        assertEquals("FINAL", acc.state().streaming!!.blocks.single().text)
        // 只发 block-end 的 tool-call 也创建稳定的 index key 行。
        val toolBlock = JSONObject().put("type", "tool-call").put("id", "call1").put("name", "run_code").put("arguments", "{\"code\":\"x\"}")
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 5, 3, blockEnd(1, toolBlock))))
        val rows = streamingChatRows(acc.state().streaming)
        assertEquals(listOf(ChatRowKind.Assistant, ChatRowKind.Tool), rows.map { it.kind })
        assertEquals(listOf("stream:a1:a:0", "stream:a1:t:1"), rows.map { it.key })
        assertEquals("call1", rows[1].toolCallId)
        assertEquals("run_code", rows[1].toolName)
    }

    @Test
    fun toolRowKeyStaysStableWhenCallIdArrivesLater() {
        val acc = ChatAccumulator()
        assertFalse(acc.applyAssistantFrame(frameStart("a1", 1)))
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 2, 0, toolDelta(1, "", "run_code", "{"))))
        val before = streamingChatRows(acc.state().streaming)
        assertEquals(listOf("stream:a1:t:1"), before.map { it.key })
        assertFalse(acc.applyAssistantFrame(frameChunk("a1", 3, 1, toolDelta(1, "call1", null, "\"code\""))))
        val after = streamingChatRows(acc.state().streaming)
        assertEquals(listOf("stream:a1:t:1"), after.map { it.key })
        assertEquals("call1", after.single().toolCallId)
        assertEquals("{\"code\"", after.single().toolArgs)
    }
}
