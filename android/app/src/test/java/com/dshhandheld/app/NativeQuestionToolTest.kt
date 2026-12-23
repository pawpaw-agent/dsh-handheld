package com.dshhandheld.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeQuestionToolTest {
    @Test
    fun parsesQuestionArgumentsStrictly() {
        val args = JSONObject().put(
            "questions",
            JSONArray()
                .put(JSONObject().put("id", "q1").put("question", "颜色？"))
                .put(JSONObject().put("id", "q2").put("question", "尺寸？")),
        ).toString()
        val questions = parseAskQuestionArgs(args)
        assertEquals(2, questions!!.size)
        assertEquals("q1", questions[0].id)
        assertEquals("颜色？", questions[0].question)
        assertNull(parseAskQuestionArgs("not json"))
        assertNull(parseAskQuestionArgs("{}"))
        assertNull(parseAskQuestionArgs("""{"questions":[]}"""))
        assertNull(parseAskQuestionArgs("""{"questions":[{"id":"q1"}]}"""))
        assertNull(parseAskQuestionArgs("""{"questions":[{"id":"q1","question":"a"},{"id":"q1","question":"b"}]}"""))
        assertNull(parseAskQuestionArgs("""{"questions":["x"]}"""))
    }

    @Test
    fun parsesAnswersAndPairsWithQuestions() {
        val result = JSONObject().put(
            "answers",
            JSONArray()
                .put(JSONObject().put("id", "q1").put("selected", JSONArray().put("红色")).put("custom", ""))
                .put(JSONObject().put("id", "q2").put("selected", JSONArray()).put("custom", "大号")),
        ).toString()
        val answers = parseAskQuestionAnswers(result)
        assertEquals(2, answers!!.size)
        assertEquals(listOf("红色"), answers[0].selected)
        assertEquals("大号", answers[1].custom)
        assertTrue(parseAskQuestionAnswers("""{"answers":[]}""")!!.isEmpty())
        assertNull(parseAskQuestionAnswers("not json"))
        assertNull(parseAskQuestionAnswers("{}"))
        assertNull(parseAskQuestionAnswers("""{"answers":[{"id":"q1"}]}"""))
        assertNull(parseAskQuestionAnswers("""{"answers":[{"id":"q1","selected":[1]}]}"""))
        assertNull(parseAskQuestionAnswers("""{"answers":[{"id":"q1","selected":[],"custom":3}]}"""))

        val questions = listOf(AskQuestionToolQuestion("q1", "颜色？"), AskQuestionToolQuestion("q2", "尺寸？"))
        val paired = pairAskQuestionAnswers(questions, answers)
        assertEquals(listOf("红色"), paired!!["q1"])
        assertEquals(listOf("大号"), paired["q2"])
        assertNull(pairAskQuestionAnswers(questions, answers.take(1)))
        assertNull(pairAskQuestionAnswers(questions, listOf(answers[0], answers[0])))
        assertEquals(2, askQuestionAnsweredCount(answers))
    }

    @Test
    fun buildsQuestionSummary() {
        val questions = listOf(AskQuestionToolQuestion("q1", "请选择颜色"), AskQuestionToolQuestion("q2", "尺寸？"))
        assertEquals("请选择颜色", askQuestionSummary(questions, null))
        assertEquals("提问", askQuestionSummary(listOf(AskQuestionToolQuestion("q", "  ")), null))
        val answers = listOf(AskQuestionToolAnswer("q1", listOf("红"), ""), AskQuestionToolAnswer("q2", emptyList(), ""))
        assertEquals("已回答 1/2", askQuestionSummary(questions, answers))
        assertEquals("已回答 2/2", askQuestionSummary(questions, listOf(AskQuestionToolAnswer("q1", emptyList(), "蓝"), AskQuestionToolAnswer("q2", listOf("大"), ""))))
    }

    @Test
    fun mapsAskQuestionErrorStates() {
        assertEquals(AskQuestionErrorState("已取消", "本轮已取消，未提交回答"), askQuestionErrorState("ASK_CANCELLED"))
        assertEquals(AskQuestionErrorState("已中断", "本轮已中断，未提交回答"), askQuestionErrorState(" ASK_ABORTED "))
        assertNull(askQuestionErrorState(""))
        assertNull(askQuestionErrorState("OTHER"))
        assertNull(askQuestionErrorState(null))
    }

    @Test
    fun parsesUserQuestionsProjectionAndPendingResult() {
        val wrapped = parseUserQuestionsProjection(
            JSONObject("""{"questions":{"active":[{"callId":"c1"}],"settled":[{"callId":"c2","answers":[{"id":"q1","selected":["红色"],"custom":""}]}]}}"""),
        )!!
        assertTrue(wrapped.available)
        assertEquals(setOf("c1"), wrapped.activeCallIds)
        assertEquals(1, wrapped.settledAnswers["c2"]!!.size)
        assertEquals("红色", wrapped.settledAnswers["c2"]!![0].selected.single())
        val direct = parseUserQuestionsProjection(JSONObject("""{"active":[],"settled":[]}"""))!!
        assertTrue(direct.available)
        assertTrue(direct.activeCallIds.isEmpty())
        assertTrue(direct.settledAnswers.isEmpty())
        assertNull(parseUserQuestionsProjection(null))
        assertNull(parseUserQuestionsProjection(JSONObject("""{"active":[]}""")))
        assertNull(parseUserQuestionsProjection(JSONObject("""{"active":[{}],"settled":[]}""")))
        assertNull(parseUserQuestionsProjection(JSONObject("""{"active":[],"settled":[{"callId":"c","answers":[{"id":"q"}]}]}""")))

        assertTrue(isAskQuestionPendingResult("""{"pending":true,"callId":"c1"}"""))
        assertTrue(!isAskQuestionPendingResult("""{"pending":true}"""))
        assertTrue(!isAskQuestionPendingResult("""{"pending":false,"callId":"c1"}"""))
        assertTrue(!isAskQuestionPendingResult("not json"))
    }

    @Test
    fun resolvesProjectionAskCardStates() {
        val questions = listOf(AskQuestionToolQuestion("q1", "颜色？"), AskQuestionToolQuestion("q2", "尺寸？"))
        val pending = """{"pending":true,"callId":"c1"}"""
        val active = resolveAskQuestionCardState(questions, pending, false, null, active = true, settledAnswers = null, projectionAvailable = true)
        assertEquals("已继续工作，仍可回答", active.header)
        assertEquals("等待中的问题仍可在输入框中回答", active.detail)
        assertTrue(!active.closed)
        val closed = resolveAskQuestionCardState(questions, pending, false, null, active = false, settledAnswers = emptyList(), projectionAvailable = true)
        assertEquals("已结束", closed.header)
        assertEquals("该问题已结束，结果见下方对话", closed.detail)
        assertTrue(closed.closed)
        val settled = listOf(AskQuestionToolAnswer("q1", listOf("红"), ""), AskQuestionToolAnswer("q2", emptyList(), ""))
        val answered = resolveAskQuestionCardState(questions, pending, false, null, active = false, settledAnswers = settled, projectionAvailable = true)
        assertEquals("已回答 1/2", answered.header)
        assertEquals(settled, answered.answers)
        val cancelled = resolveAskQuestionCardState(
            questions, "error", true, askQuestionErrorState("ASK_CANCELLED"), active = false, settledAnswers = null, projectionAvailable = true,
        )
        assertEquals("已取消", cancelled.header)
        assertEquals("本轮已取消，未提交回答", cancelled.detail)
        assertEquals("提问失败", resolveAskQuestionCardState(questions, "error", true, null, false, null, true).header)
        assertEquals("等待回答", resolveAskQuestionCardState(questions, pending, false, null, false, null, false).header)
        val stale = resolveAskQuestionCardState(questions, pending, false, null, false, null, true)
        assertEquals("已结束", stale.header)
        assertTrue(stale.closed)
        assertEquals("颜色？", resolveAskQuestionCardState(questions, "[]", false, null, false, null, true).header)
    }

    @Test
    fun parsesQuestionOptionalMetadata() {
        val args = """{"questions":[{"id":"q1","question":"选颜色","header":"配置","detail":" 这是计划内容 ","multiSelect":true,"options":[{"label":"红色","description":"暖色"},{"label":" 蓝色 "},{"label":""},"bad"]}]}"""
        val q = parseAskQuestionArgs(args)!!.single()
        assertEquals("配置", q.header)
        assertEquals("这是计划内容", q.detail)
        assertTrue(q.multiSelect)
        assertEquals(listOf("红色", "蓝色"), q.options.map { it.label })
        assertEquals("暖色", q.options[0].description)
        assertEquals("", q.options[1].description)
        val plain = parseAskQuestionArgs("""{"questions":[{"id":"q","question":"问"}]}""")!!.single()
        assertEquals("", plain.header)
        assertEquals("", plain.detail)
        assertTrue(!plain.multiSelect)
        assertTrue(plain.options.isEmpty())
    }
}
