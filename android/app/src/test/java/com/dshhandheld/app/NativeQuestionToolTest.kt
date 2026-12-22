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
}
