package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeTodoToolTest {
    @Test
    fun parsesTodoToolArgumentsStrictly() {
        val args = JSONObject()
            .put(
                "todos",
                org.json.JSONArray()
                    .put(JSONObject().put("content", " 写代码 ").put("status", "completed"))
                    .put(JSONObject().put("content", "跑测试").put("status", "in_progress"))
                    .put(JSONObject().put("content", "收尾").put("status", "pending")),
            )
            .toString()
        val items = parseTodoToolItems(args)
        assertEquals(3, items!!.size)
        assertEquals("写代码", items[0].content)
        assertEquals("completed", items[0].status)
        assertEquals("跑测试", items[1].content)
        assertEquals("in_progress", items[1].status)
        assertEquals("pending", items[2].content.drop(0).let { it }.let { items[2].status })
        assertTrue(parseTodoToolItems("""{"todos":[]}""")!!.isEmpty())
        assertNull(parseTodoToolItems("not json"))
        assertNull(parseTodoToolItems("{}"))
        assertNull(parseTodoToolItems("""{"todos":[{"content":"x","status":"done"}]}"""))
        assertNull(parseTodoToolItems("""{"todos":["x"]}"""))
        assertNull(parseTodoToolItems("""{"todos":null}"""))
    }

    @Test
    fun summarizesTodoToolCountsAndActiveItems() {
        assertEquals("已完成 0/0", todoToolSummary(emptyList()))
        assertEquals("已完成 1/2", todoToolSummary(listOf(TodoToolItem("a", "completed"), TodoToolItem("b", "pending"))))
        assertEquals(
            "已完成 1/3 · 步骤二",
            todoToolSummary(listOf(TodoToolItem("步骤一", "completed"), TodoToolItem("步骤二", "in_progress"), TodoToolItem("步骤三", "pending"))),
        )
        assertEquals(
            "已完成 1/4 · 当前 +1",
            todoToolSummary(listOf(TodoToolItem("完成", "completed"), TodoToolItem("当前", "in_progress"), TodoToolItem("并行", "in_progress"), TodoToolItem("待办", "pending"))),
        )
    }
}
