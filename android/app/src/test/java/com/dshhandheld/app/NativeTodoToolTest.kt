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

    @Test
    fun buildsInitialAndChangedTodoDiffs() {
        val initial = buildTodoDiff(
            listOf(TodoToolItem("a", "pending"), TodoToolItem("b", "in_progress")),
            previous = null,
        )
        assertEquals(0, initial.unchanged.size)
        assertEquals(2, initial.added)
        assertEquals(0, initial.updated)
        assertEquals(0, initial.removed)
        assertEquals("新增 2", initial.summary)
        assertEquals("首次记录", initial.caption)
        assertTrue(!initial.previousKnown)
        assertEquals(listOf(TodoDiffChange.Added, TodoDiffChange.Added), initial.rows.map { it.change })

        val changed = buildTodoDiff(
            listOf(TodoToolItem("a", "completed"), TodoToolItem("b", "in_progress"), TodoToolItem("d", "pending")),
            previous = listOf(TodoToolItem("a", "pending"), TodoToolItem("b", "in_progress"), TodoToolItem("c", "pending")),
        )
        assertEquals(1, changed.added)
        assertEquals(1, changed.updated)
        assertEquals(1, changed.removed)
        assertEquals("新增 1 · 更新 1 · 移除 1", changed.summary)
        assertEquals("与上次清单相比", changed.caption)
        assertTrue(changed.previousKnown)
        assertEquals(listOf(TodoDiffChange.Updated, TodoDiffChange.Added, TodoDiffChange.Removed), changed.rows.map { it.change })
        assertEquals("pending", changed.rows[0].previousStatus)
        assertEquals("c", changed.rows[2].item.content)
        assertEquals(listOf(TodoToolItem("b", "in_progress")), changed.unchanged)
    }

    @Test
    fun reportsMovedItemsAndNoChanges() {
        val moved = buildTodoDiff(
            listOf(TodoToolItem("b", "pending"), TodoToolItem("a", "pending")),
            previous = listOf(TodoToolItem("a", "pending"), TodoToolItem("b", "pending")),
        )
        assertEquals(0, moved.added)
        assertEquals(2, moved.updated)
        assertEquals(0, moved.removed)
        assertEquals("更新 2", moved.summary)
        assertTrue(moved.unchanged.isEmpty())
        assertTrue(moved.rows.all { it.change == TodoDiffChange.Moved })
        assertEquals("", moved.rows[0].previousStatus)

        val same = buildTodoDiff(
            listOf(TodoToolItem("a", "completed"), TodoToolItem("b", "pending")),
            previous = listOf(TodoToolItem("a", "completed"), TodoToolItem("b", "pending")),
        )
        assertTrue(same.rows.isEmpty())
        assertEquals(2, same.unchanged.size)
        assertEquals("清单没有变化", same.summary)
        assertEquals("已完成", todoStatusLabel("completed"))
        assertEquals("待处理", todoStatusLabel("pending"))
        assertEquals("进行中", todoStatusLabel("in_progress"))
        assertEquals("状态变化", todoDiffChangeLabel(TodoDiffChange.Updated))
        assertEquals("顺序调整", todoDiffChangeLabel(TodoDiffChange.Moved))
        assertEquals("新增", todoDiffChangeLabel(TodoDiffChange.Added))
        assertEquals("移除", todoDiffChangeLabel(TodoDiffChange.Removed))
    }
}
