package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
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

    private fun frameStart(attemptId: String, turn: Int = 1, step: Int = 1): JSONObject =
        JSONObject().put("type", "start").put("attemptId", attemptId).put("revision", 1)
            .put("startedAfterSeq", 1).put("turn", turn).put("step", step)

    private fun frameChunk(attemptId: String, index: Int, chunk: JSONObject): JSONObject =
        JSONObject().put("type", "chunk").put("attemptId", attemptId).put("revision", 1)
            .put("index", index).put("time", 1000 + index).put("chunk", chunk)

    private fun frameEnd(attemptId: String, index: Int, kind: String, eventType: String = ""): JSONObject {
        val outcome = JSONObject().put("kind", kind)
        if (eventType.isNotEmpty()) outcome.put("eventType", eventType).put("seq", 99)
        return JSONObject().put("type", "end").put("attemptId", attemptId).put("revision", 1)
            .put("index", index).put("outcome", outcome)
    }

    private fun liveEvent(seq: Long, type: String, data: JSONObject): JSONObject =
        JSONObject().put("type", "event").put(
            "event",
            JSONObject().put("seq", seq).put("time", 5000 + seq).put("type", type).put("data", data),
        )

    private fun durableAssistantMessage(seq: Long, turn: Int = 1, step: Int = 1): JSONObject {
        val message = JSONObject().put("role", "assistant").put(
            "content",
            JSONArray()
                .put(JSONObject().put("type", "reasoning").put("text", "thinking hard"))
                .put(JSONObject().put("type", "text").put("text", "Hello world!")),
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
        assertEquals(listOf("stream:a1:r:0", "stream:a1:t:call1", "stream:a1:a:2"), rows.map { it.key })
        assertEquals("run_code", rows[1].toolName)
        assertEquals("hello", rows[2].text)

        // baseline nextIndex=7，下一条 live chunk 必须是 index 7；index 8 被忽略。
        acc.applyAssistantFrame(frameChunk("a1", 8, chunkDelta("text-delta", 2, "!")))
        acc.applyAssistantFrame(frameChunk("a1", 7, chunkDelta("text-delta", 2, "!")))
        assertEquals("hello!", acc.state().streaming!!.blocks.last().text)
        assertTrue(acc.state().streaming!!.settled.not())
    }

    @Test
    fun liveFramesStreamBlocksOrderedByIndexAndSettleOnDurableMessage() {
        val acc = ChatAccumulator()
        acc.applyAssistantFrame(frameChunk("a1", 0, chunkDelta("text-delta", 0, "ignored")))
        assertNull(acc.state().streaming)

        acc.applyAssistantFrame(frameStart("a1"))
        acc.applyAssistantFrame(frameChunk("a1", 0, chunkDelta("reasoning-delta", 0, "thinking ")))
        acc.applyAssistantFrame(frameChunk("a1", 1, chunkDelta("reasoning-delta", 0, "hard")))
        acc.applyAssistantFrame(frameChunk("a1", 2, toolDelta(1, "call1", "run_code", "{")))
        acc.applyAssistantFrame(frameChunk("a1", 3, toolDelta(1, "call1", null, "\"code\"")))
        acc.applyAssistantFrame(frameChunk("a1", 4, chunkDelta("text-delta", 2, "Hello ")))
        acc.applyAssistantFrame(frameChunk("bad-attempt", 5, chunkDelta("text-delta", 2, "ignored")))
        acc.applyAssistantFrame(frameChunk("a1", 6, chunkDelta("text-delta", 2, "gap")))
        acc.applyAssistantFrame(frameChunk("a1", 5, chunkDelta("text-delta", 2, "world")))

        val stream = acc.state().streaming!!
        assertEquals(listOf("reasoning", "tool", "text"), stream.blocks.map { it.kind })
        assertEquals("thinking hard", stream.blocks[0].text)
        assertEquals("run_code", stream.blocks[1].toolName)
        assertEquals("{\"code\"", stream.blocks[1].toolArgs)
        assertEquals("Hello world", stream.blocks[2].text)
        assertEquals(listOf(ChatRowKind.Reasoning, ChatRowKind.Tool, ChatRowKind.Assistant), streamingChatRows(stream).map { it.kind })

        acc.applyAssistantFrame(frameEnd("a1", 6, "committed", "assistant/message"))
        val settled = acc.state().streaming
        assertNotNull(settled)
        assertTrue(settled!!.settled)
        assertEquals("Hello world", settled.blocks.last().text)

        acc.applyAssistantFrame(frameChunk("a1", 6, chunkDelta("text-delta", 2, "late")))
        assertEquals("Hello world", acc.state().streaming!!.blocks.last().text)

        acc.applyLive(durableAssistantMessage(99, turn = 1, step = 1))
        val state = acc.state()
        assertNull(state.streaming)
        assertTrue(state.rows.any { it.kind == ChatRowKind.Reasoning && it.text == "thinking hard" })
        assertTrue(state.rows.any { it.kind == ChatRowKind.Assistant && it.text == "Hello world!" })
    }

    @Test
    fun abandonedOrNonMessageSettlementClearsStreaming() {
        val acc = ChatAccumulator()
        acc.applyAssistantFrame(frameStart("a1"))
        acc.applyAssistantFrame(frameChunk("a1", 0, chunkDelta("text-delta", 0, "partial")))
        acc.applyAssistantFrame(frameEnd("a1", 1, "abandoned"))
        assertNull(acc.state().streaming)

        acc.applyAssistantFrame(frameStart("a2"))
        acc.applyAssistantFrame(frameChunk("a2", 0, chunkDelta("text-delta", 0, "partial2")))
        acc.applyAssistantFrame(frameEnd("a2", 1, "committed", "assistant/attempt"))
        assertNull(acc.state().streaming)
    }

    @Test
    fun durableAttemptAndTurnEventsClearStreaming() {
        val acc = ChatAccumulator()
        acc.applyAssistantFrame(frameStart("a1", turn = 1, step = 1))
        acc.applyAssistantFrame(frameChunk("a1", 0, chunkDelta("text-delta", 0, "open")))
        acc.applyLive(
            liveEvent(10, "assistant/attempt", JSONObject().put("turn", 1).put("step", 1).put("stream", JSONArray())),
        )
        assertNull(acc.state().streaming)

        // 新的 attempt 继续流式；turn/end 兜底清理，避免幽灵气泡。
        acc.applyAssistantFrame(frameStart("a2", turn = 1, step = 2))
        acc.applyAssistantFrame(frameChunk("a2", 0, chunkDelta("text-delta", 0, "again")))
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
        acc.applyAssistantFrame(frameStart("old"))
        acc.applyAssistantFrame(frameChunk("old", 0, chunkDelta("text-delta", 0, "stale")))
        acc.applyAssistantFrame(frameStart("never")) // active 已存在：忽略重复 start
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
}
