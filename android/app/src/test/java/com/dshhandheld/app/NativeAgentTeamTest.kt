package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAgentTeamTest {
    @Test
    fun parsesTeamProjectionTasksAndSubagentCatalog() {
        val raw = JSONObject(
            """{"kind":"sequenced","asOfSeq":12,"values":{"agentTeam":{"enabled":true,"failure":"bad record","tasks":[{"id":"t1","revision":2,"subject":"审查改动","description":"查看差异并回复","status":"in_progress","ownerId":"s1","ownerName":"lead/reviewer","blockedBy":[],"ready":true},{"id":"t2","revision":1,"subject":"写测试","description":"覆盖解析","status":"pending","blockedBy":["t1"],"ready":false},{"id":"t3","revision":1,"subject":"文档","description":"","status":"pending","ownerId":"s2","ready":true},{"id":"t4","revision":3,"subject":"完成项","description":"done","status":"completed","ownerId":"s2","ownerName":"writer","ready":true},{"id":"t5","revision":1,"subject":"已删除","description":"","status":"deleted"}]},"subagentCatalog":[{"id":"s1","createdAt":123,"mode":"continuable","label":"审查代码","name":"reviewer"},{"id":"s2","createdAt":2,"mode":"external","label":"外部任务"}]}}""",
        )
        val snap = parseAgentTeamSnapshot(raw)
        assertNotNull(snap)
        val team = snap!!.team!!
        assertTrue(team.enabled)
        assertEquals("bad record", team.failure)
        assertEquals(4, team.tasks.size)
        assertEquals("t1", team.tasks[0].id)
        assertEquals("lead/reviewer", team.tasks[0].ownerName)
        assertEquals("t2", team.tasks[1].id)
        assertEquals(listOf("t1"), team.tasks[1].blockedBy)
        assertFalse(team.tasks[1].ready)
        assertEquals(2, snap.subagents.size)
        assertEquals("s1", snap.subagents[0].id)
        assertEquals("审查代码", snap.subagents[0].label)
        assertEquals("continuable", snap.subagents[0].mode)
        assertEquals(123L, snap.subagents[0].createdAt)
        assertEquals("external", snap.subagents[1].mode)
        assertEquals("s2", snap.subagents[1].id)
    }

    @Test
    fun handlesMissingOrMalformedProjectionData() {
        val noTeam = parseAgentTeamSnapshot(JSONObject("""{"values":{"subagentCatalog":[]}}"""))!!
        assertNull(noTeam.team)
        assertTrue(noTeam.subagents.isEmpty())
        assertNull(parseAgentTeamSnapshot(JSONObject("{}")))
        assertNull(parseAgentTeamSnapshot(null))

        val badTasks = parseAgentTeamSnapshot(
            JSONObject("""{"values":{"agentTeam":{"enabled":false,"tasks":[{"id":"","status":"pending"},{"id":"ok","status":"unknown"},{"id":"t","status":"pending","subject":"x"}]}}}"""),
        )!!
        assertEquals(1, badTasks.team!!.tasks.size)
        assertEquals("t", badTasks.team!!.tasks[0].id)
        assertFalse(badTasks.team!!.enabled)
        assertNull(badTasks.team!!.failure)
    }

    @Test
    fun groupsTasksAndComputesStatusOwnerAndSubagentLabels() {
        fun task(id: String, status: String, ownerName: String = "", ownerId: String = "", ready: Boolean = true, blockedBy: List<String> = emptyList()) =
            NativeAgentTeamTask(id, 1, "s-$id", "d-$id", status, ownerId, ownerName, blockedBy, ready)

        val ordered = groupAgentTeamTasks(
            listOf(
                task("c1", "completed"),
                task("p1", "pending"),
                task("ip1", "in_progress"),
                task("c2", "completed"),
                task("p2", "pending", ready = false, blockedBy = listOf("ip1")),
            ),
        )
        assertEquals(listOf("ip1", "p1", "p2", "c2", "c1"), ordered.map { it.id })
        assertEquals("进行中", agentTeamTaskStatusLabel(task("x", "in_progress")))
        assertEquals("已完成", agentTeamTaskStatusLabel(task("x", "completed")))
        assertEquals("待处理", agentTeamTaskStatusLabel(task("x", "pending")))
        assertEquals("被依赖阻塞", agentTeamTaskStatusLabel(task("x", "pending", ready = false)))
        assertEquals("被依赖阻塞", agentTeamTaskStatusLabel(task("x", "pending", blockedBy = listOf("a"))))

        assertEquals("未分配", agentTeamTaskOwnerLabel(task("x", "pending")))
        assertEquals("owner-id", agentTeamTaskOwnerLabel(task("x", "pending", ownerId = "owner-id")))
        assertEquals("reviewer", agentTeamTaskOwnerLabel(task("x", "pending", ownerId = "owner-id", ownerName = "reviewer")))

        val entry = NativeSubagentCatalogEntry("s1", 10, "continuable", "审查代码", "reviewer")
        assertEquals("审查代码", subagentDisplayName(entry))
        assertEquals("可继续对话", subagentModeLabel(entry))
        assertEquals("reviewer", subagentDisplayName(entry.copy(label = "")))
        assertEquals("s1", subagentDisplayName(entry.copy(label = "", name = "")))
        assertEquals("一次性", subagentModeLabel(entry.copy(mode = "one-shot")))
        assertEquals("外部任务", subagentModeLabel(entry.copy(mode = "external")))
        assertEquals("子智能体", subagentModeLabel(entry.copy(mode = "unknown")))
    }

    @Test
    fun parsesSetEnabledEnvelopeAndErrors() {
        assertTrue(parseAgentTeamSetEnvelope("""{"ok":true}""").ok)
        val notFound = parseAgentTeamSetEnvelope("""{"ok":false,"error":{"code":"session/not-found","message":"session not found"}}""")
        assertFalse(notFound.ok)
        assertEquals("session/not-found", notFound.errorCode)
        assertEquals("会话不存在或已结束，请刷新后重试。", agentTeamErrorMessage(notFound.errorCode, notFound.errorMessage))
        assertEquals("当前会话不支持智能体团队协作设置。", agentTeamErrorMessage("gateway/bad-request", null))
        assertEquals("智能体团队设置保存失败：Host offline", agentTeamErrorMessage("gateway/internal", "Host offline"))
        assertEquals("智能体团队设置保存失败，请稍后重试。", agentTeamErrorMessage(null, null))
        assertFalse(parseAgentTeamSetEnvelope("bad").ok)
    }

    @Test
    fun flattensNestedSubagentCatalogDepthFirstWithPathsCyclesAndCaps() {
        fun entry(id: String, mode: String, label: String = "", name: String = "") =
            NativeSubagentCatalogEntry(id, 0L, mode, label, name)

        val catalogs = mapOf(
            "root" to listOf(entry("a", "continuable", "审查", "reviewer"), entry("ext", "external", "外部任务")),
            "a" to listOf(entry("b", "one-shot", "测试"), entry("root", "continuable", "回环")),
            "b" to listOf(entry("c", "continuable", "文档")),
            "c" to listOf(entry("a", "continuable", "重复")),
            "ext" to listOf(entry("hidden", "continuable", "不应展开")),
        )
        val flat = flattenSubagentCatalog("root", catalogs)
        assertEquals(listOf("a", "b", "c", "ext"), flat.map { it.entry.id })
        assertEquals(listOf(1, 2, 3, 1), flat.map { it.depth })
        assertEquals(listOf("root", "a", "b", "root"), flat.map { it.parentId })
        assertEquals(emptyList<String>(), flat[0].ancestors)
        assertEquals(listOf("审查"), flat[1].ancestors)
        assertEquals(listOf("审查", "测试"), flat[2].ancestors)
        assertEquals("审查 / 测试", subagentAncestorLabel(flat[2]))

        // external 的后代不展开；深度与总数上限生效。
        assertEquals(listOf("a", "b", "ext"), flattenSubagentCatalog("root", catalogs, maxDepth = 2).map { it.entry.id })
        assertEquals(listOf("a", "b"), flattenSubagentCatalog("root", catalogs, maxNodes = 2).map { it.entry.id })
        // 重复 id 只出现一次；根目录为空时返回空。
        val duplicate = mapOf(
            "root" to listOf(entry("a", "continuable", "一"), entry("a", "continuable", "二")),
        )
        assertEquals(listOf("a"), flattenSubagentCatalog("root", duplicate).map { it.entry.id })
        assertTrue(flattenSubagentCatalog("root", emptyMap()).isEmpty())
    }

    @Test
    fun showsParentTitleWithSafeFallback() {
        val parent = NativeSessionItem("p1", "项目 A", "", false, false, 0L)
        assertEquals("项目 A", mobileSessionParentTitle(parent))
        assertEquals("父会话", mobileSessionParentTitle(parent.copy(title = "")))
        assertEquals("父会话", mobileSessionParentTitle(parent.copy(title = "p1")))
    }

    @Test
    fun formatsSubagentStopConfirmationAndErrors() {
        assertEquals("将停止子会话「子A」当前正在进行的回合；会话与历史保留，不会归档。", subagentStopConfirmBody(" 子A ", "s1"))
        assertEquals("将停止子会话「s1」当前正在进行的回合；会话与历史保留，不会归档。", subagentStopConfirmBody(" ", "s1"))
        assertEquals(
            "将停止子会话「子A」及其 2 个运行中的下级子会话当前正在进行的回合；会话与历史保留，不会归档。",
            subagentStopConfirmBody("子A", "s1", 2),
        )
        assertNull(parseSubagentStopError("""{"ok":true,"value":{"cancelled":true}}"""))
        assertEquals("请求被拒绝", parseSubagentStopError("""{"ok":false,"error":{"code":"x","message":"请求被拒绝"}}"""))
        assertEquals("停止请求被拒绝", parseSubagentStopError("""{"ok":false,"error":{}}"""))
        assertEquals("停止响应格式异常", parseSubagentStopError("not-json"))
        assertEquals("停止响应格式异常", parseSubagentStopError(""))
    }

    @Test
    fun formatsSubagentCreatedAgeLabels() {
        assertEquals("", subagentAgeLabel(0L, 1000L))
        assertEquals("刚刚创建", subagentAgeLabel(10_000L, 20_000L))
        assertEquals("刚刚创建", subagentAgeLabel(10_000L, 50_000L))
        assertEquals("创建于 1 分钟前", subagentAgeLabel(1_000L, 61_000L))
        assertEquals("创建于 5 分钟前", subagentAgeLabel(1_000L, 301_000L))
        assertEquals("创建于 1 小时前", subagentAgeLabel(1_000L, 3_601_000L))
        assertEquals("创建于 2 小时前", subagentAgeLabel(1_000L, 7_201_000L + 59L * 60_000L))
        assertEquals("创建于 1 天前", subagentAgeLabel(1_000L, 1000L + 24L * 3_600_000L))
        assertEquals("创建于 2 天前", subagentAgeLabel(1_000L, 2000L + 2L * 24L * 3_600_000L))
        assertEquals("刚刚创建", subagentAgeLabel(20_000L, 10_000L))
    }

    @Test
    fun ordersSubagentStopTargetsChildrenFirst() {
        fun node(id: String, parent: String) = NativeSubagentNode(
            NativeSubagentCatalogEntry(id, 0L, "continuable", id, id),
            parent, 1, emptyList(),
        )
        val nodes = listOf(node("a", "root"), node("b", "a"), node("c", "b"), node("d", "a"))
        assertEquals(listOf("c", "b", "a"), subagentStopTargets("a", nodes, setOf("a", "b", "c")))
        assertEquals(listOf("c", "b", "d", "a"), subagentStopTargets("a", nodes, null))
        assertEquals(listOf("x"), subagentStopTargets("x", nodes, setOf("x", "b")))
        assertEquals(listOf("a"), subagentStopTargets("a", emptyList(), setOf("a", "b")))
        val cyclic = listOf(node("a", "b"), node("b", "a"))
        assertEquals(listOf("b", "a"), subagentStopTargets("a", cyclic, setOf("a", "b")))
    }

    @Test
    fun filtersAgentTeamTasksBySearchQuery() {
        fun task(id: String, subject: String, description: String = "", ownerName: String = "", ownerId: String = "", status: String = "pending") =
            NativeAgentTeamTask(id, 1, subject, description, status, ownerId, ownerName, emptyList(), true)
        val tasks = listOf(
            task("t1", "整理移动端截图", "上传到文档", "Alice", "agent-a", "in_progress"),
            task("t2", "修复构建脚本", "清理缓存", "Bob", "agent-b", "completed"),
            task("t3", "补充测试", "", "", "agent-c", "pending"),
        )
        assertEquals(tasks, filterAgentTeamTasks(tasks, ""))
        assertEquals(tasks, filterAgentTeamTasks(tasks, "  "))
        assertEquals(listOf(tasks[0]), filterAgentTeamTasks(tasks, "截图"))
        assertEquals(listOf(tasks[0]), filterAgentTeamTasks(tasks, "上传到文档"))
        assertEquals(listOf(tasks[1]), filterAgentTeamTasks(tasks, "bob"))
        assertEquals(listOf(tasks[1]), filterAgentTeamTasks(tasks, "AGENT-B"))
        assertEquals(listOf(tasks[1]), filterAgentTeamTasks(tasks, "已完成"))
        assertEquals(listOf(tasks[2]), filterAgentTeamTasks(tasks, "agent-c"))
        assertEquals(listOf(tasks[0]), filterAgentTeamTasks(tasks, "进行中"))
        assertEquals(3, filterAgentTeamTasks(tasks, "agent").size)
        val blocked = task("t4", "等待依赖", "", "Carol", "agent-d").copy(ready = false)
        assertEquals(listOf(blocked), filterAgentTeamTasks(listOf(blocked), "阻塞"))
        assertTrue(filterAgentTeamTasks(tasks, "missing").isEmpty())
    }

    @Test
    fun filtersSubagentNodesBySearchQuery() {
        fun node(id: String, name: String, label: String, mode: String = "continuable", parent: String = "root", ancestors: List<String> = emptyList()) =
            NativeSubagentNode(NativeSubagentCatalogEntry(id, 0L, mode, label, name), parent, 1, ancestors)
        val nodes = listOf(
            node("agent-a", "Code Reviewer", "代码审查", parent = "root"),
            node("agent-b", "Docs Writer", "文档助手", mode = "task", parent = "root", ancestors = listOf("Code Reviewer")),
            node("agent-c", "Tester", "测试", mode = "external", parent = "agent-a"),
        )
        assertEquals(nodes, filterSubagentNodes(nodes, ""))
        assertEquals(nodes, filterSubagentNodes(nodes, "  "))
        assertEquals(listOf(nodes[0], nodes[1]), filterSubagentNodes(nodes, "reviewer"))
        assertEquals(listOf(nodes[0]), filterSubagentNodes(nodes, "代码审查"))
        assertEquals(listOf(nodes[0], nodes[1]), filterSubagentNodes(nodes, "CODE REVIEWER").filter { it.depth == 1 })
        assertEquals(listOf(nodes[1]), filterSubagentNodes(nodes, "文档助手"))
        assertEquals(listOf(nodes[1]), filterSubagentNodes(nodes, "DOCS"))
        assertEquals(listOf(nodes[1]), filterSubagentNodes(nodes, "task"))
        assertEquals(listOf(nodes[1]), filterSubagentNodes(nodes, "agent-b"))
        assertEquals(listOf(nodes[0], nodes[2]), filterSubagentNodes(nodes, "agent-a"))
        assertEquals(listOf(nodes[2]), filterSubagentNodes(nodes, "agent-c"))
        assertTrue(filterSubagentNodes(nodes, "missing").isEmpty())
    }
}
