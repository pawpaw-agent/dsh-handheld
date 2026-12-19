package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 发送对话对齐 web：inbox 队列/待插话解析、splice 更新、busyEnter 模式解析。 */
class NativeChatQueueTest {
    private fun msg(id: String, text: String, sourceKind: String = "user", rpcId: String = ""): JSONObject {
        val source = JSONObject().put("kind", sourceKind)
        if (rpcId.isNotEmpty()) source.put("rpcId", rpcId)
        return JSONObject()
            .put("id", id)
            .put("role", "user")
            .put("source", source)
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
    }

    private fun liveEvent(seq: Long, type: String, data: JSONObject): JSONObject =
        JSONObject().put("type", "event").put(
            "event",
            JSONObject().put("seq", seq).put("time", seq).put("type", type).put("data", data),
        )

    private fun splice(target: String, start: Int, removed: Int, vararg inserted: JSONObject): JSONObject {
        val arr = JSONArray()
        inserted.forEach { arr.put(it) }
        return JSONObject()
            .put("target", target)
            .put("start", start)
            .put("inserted", arr)
            .apply { if (removed > 0) put("removedCount", removed) }
    }

    @Test
    fun queuedInputParsesTextAttachmentsAndEditability() {
        val textOnly = parseQueuedInput(msg("m1", "hello", rpcId = "rpc1"))
        assertTrue(textOnly != null && textOnly.editable)
        assertEquals("hello", textOnly!!.text)
        assertEquals("hello", textOnly.preview)
        assertEquals("user", textOnly.sourceKind)
        assertEquals("rpc1", textOnly.sourceRpcId)

        val withImage = JSONObject()
            .put("id", "m2")
            .put("role", "user")
            .put("source", JSONObject().put("kind", "user"))
            .put(
                "content",
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "看图"))
                    .put(
                        JSONObject().put("type", "image")
                            .put("attachment", JSONObject().put("attachmentId", "sha256:a").put("name", "shot.png")),
                    ),
            )
        val parsed = parseQueuedInput(withImage)!!
        assertFalse(parsed.editable)
        assertEquals("看图", parsed.preview)
        assertEquals(1, parsed.images.size)
        assertEquals("shot.png", parsed.attachments.single().name)
        assertEquals("image", parsed.attachments.single().kind)

        val attachmentOnly = JSONObject()
            .put("id", "m3")
            .put("role", "user")
            .put("source", JSONObject().put("kind", "user"))
            .put(
                "content",
                JSONArray().put(
                    JSONObject().put("type", "file")
                        .put("attachment", JSONObject().put("name", "a.pdf").put("bytes", 12L)),
                ),
            )
        val only = parseQueuedInput(attachmentOnly)!!
        assertFalse(only.editable)
        assertEquals("a.pdf", only.preview)
    }

    @Test
    fun snapshotProjectionsSeedQueueAndPendingSteering() {
        val inbox = JSONObject()
            .put("next-turn", JSONArray().put(msg("q1", "queued one")))
            .put(
                "next-step",
                JSONArray()
                    .put(msg("s1", "steered one", rpcId = "r1"))
                    .put(msg("ctx1", "approval note", sourceKind = "user-approval")),
            )
        val acc = ChatAccumulator()
        acc.seed(JSONArray(), JSONObject().put("values", JSONObject().put("inbox", inbox)))
        val state = acc.state()
        assertEquals(listOf("q1"), state.queuedInputs.map { it.id })
        assertEquals(listOf("s1"), state.pendingSteering.map { it.id })
    }

    @Test
    fun liveSpliceUpdatesBothQueues() {
        val acc = ChatAccumulator()
        acc.seed(JSONArray(), JSONObject().put("values", JSONObject().put("inbox", JSONObject())))
        acc.applyLive(liveEvent(1, "agent/inbox/spliced", splice("next-turn", 0, 0, msg("q1", "one"), msg("q2", "two"))))
        assertEquals(listOf("q1", "q2"), acc.state().queuedInputs.map { it.id })

        acc.applyLive(liveEvent(2, "agent/inbox/spliced", splice("next-turn", 0, 1, msg("q1", "one edited"))))
        val edited = acc.state().queuedInputs
        assertEquals(listOf("q1", "q2"), edited.map { it.id })
        assertEquals("one edited", edited.first().text)

        acc.applyLive(liveEvent(3, "agent/inbox/spliced", splice("next-turn", 0, 1)))
        assertEquals(listOf("q2"), acc.state().queuedInputs.map { it.id })

        acc.applyLive(liveEvent(4, "agent/inbox/spliced", splice("next-step", 0, 0, msg("q2", "two", rpcId = "r2"))))
        assertEquals(listOf("q2"), acc.state().pendingSteering.map { it.id })
    }

    @Test
    fun durableUserMessageFiltersPendingSteeringButNotQueue() {
        val inbox = JSONObject()
            .put("next-turn", JSONArray().put(msg("q1", "queued")))
            .put("next-step", JSONArray().put(msg("s1", "steered", rpcId = "r1")))
        val acc = ChatAccumulator()
        acc.seed(JSONArray(), JSONObject().put("values", JSONObject().put("inbox", inbox)))
        assertEquals(listOf("s1"), acc.state().pendingSteering.map { it.id })

        val data = JSONObject()
            .put("id", "s1")
            .put("role", "user")
            .put("source", JSONObject().put("kind", "user").put("rpcId", "r1"))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "steered")))
        acc.applyLive(liveEvent(10, "user/message", data))
        val state = acc.state()
        assertTrue(state.pendingSteering.isEmpty())
        assertEquals(listOf("q1"), state.queuedInputs.map { it.id })
        assertEquals("s1", state.rows.single { it.kind == ChatRowKind.User }.messageId)
    }

    @Test
    fun replaceInboxReplacesBothQueues() {
        val acc = ChatAccumulator()
        acc.replaceInbox(
            JSONObject()
                .put("next-turn", JSONArray().put(msg("a", "first")))
                .put("next-step", JSONArray().put(msg("b", "second"))),
        )
        assertEquals(listOf("a"), acc.state().queuedInputs.map { it.id })
        assertEquals(listOf("b"), acc.state().pendingSteering.map { it.id })
        acc.replaceInbox(JSONObject().put("next-turn", JSONArray()).put("next-step", JSONArray()))
        assertTrue(acc.state().queuedInputs.isEmpty())
        assertTrue(acc.state().pendingSteering.isEmpty())
    }

    @Test
    fun busyEnterNormalizesAndResolvesQueueOrSteer() {
        assertEquals("queue", normalizeBusyEnter(null))
        assertEquals("queue", normalizeBusyEnter(""))
        assertEquals("queue", normalizeBusyEnter("unknown"))
        assertEquals("steer", normalizeBusyEnter("steer"))
        assertEquals("steer", normalizeBusyEnter(" steer "))
        assertEquals("queue", resolvePromptMode(running = false, busyEnter = "steer"))
        assertEquals("steer", resolvePromptMode(running = true, busyEnter = "steer"))
        assertEquals("queue", resolvePromptMode(running = true, busyEnter = "queue"))
        assertEquals("queue", resolvePromptMode(running = true, busyEnter = "bogus"))
    }
}
