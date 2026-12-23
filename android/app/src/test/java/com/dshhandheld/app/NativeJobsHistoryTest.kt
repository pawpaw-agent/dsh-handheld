package com.dshhandheld.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeJobsHistoryTest {
    @Test
    fun parsesHistoryPageWithCursorAndRetentionFlags() {
        val page = parseScheduleHistoryPage(
            JSONObject(
                """{"records":[{"scheduledAt":"2026-12-21T10:00:00Z","deliveredAt":"2026-12-21T10:00:05Z","targetSessionId":"s1","prompt":"hello"},{"scheduledAt":"2026-12-21T09:00:00Z","deliveredAt":"","targetSessionId":"s2"}],"nextBefore":"msg-9","earlierRecordsPruned":true,"earlierRecordsUnavailable":false}""",
            ),
        )
        assertEquals(2, page.records.size)
        assertEquals("s1", page.records[0].targetSessionId)
        assertEquals("2026-12-21T10:00:05Z", page.records[0].deliveredAt)
        assertEquals("hello", page.records[0].prompt)
        assertNull(page.records[1].prompt)
        assertEquals("msg-9", page.nextBefore)
        assertTrue(page.pruned)
        assertFalse(page.unavailable)

        val empty = parseScheduleHistoryPage(JSONObject("{}"))
        assertTrue(empty.records.isEmpty())
        assertNull(empty.nextBefore)
        assertFalse(empty.pruned)
        assertFalse(empty.unavailable)
        assertTrue(parseScheduleHistoryPage(null).records.isEmpty())
    }

    @Test
    fun appendsOlderRecordsAndBuildsCursorRequests() {
        val newest = NativeScheduleHistoryRecord("2026-12-21T10:00:00Z", "2026-12-21T10:00:05Z", "new")
        val older = NativeScheduleHistoryRecord("2026-12-21T09:00:00Z", "2026-12-21T09:00:05Z", "old")
        val merged = appendScheduleHistory(listOf(newest), listOf(older))
        assertEquals(listOf("new", "old"), merged.map { it.targetSessionId })

        val first = scheduleHistoryRequest("task-1")
        val firstRequest = first.getJSONObject("request")
        assertEquals("task-1", firstRequest.getString("id"))
        assertEquals(20, firstRequest.getInt("limit"))
        assertFalse(firstRequest.has("before"))

        val next = scheduleHistoryRequest("task-1", limit = 20, before = "msg-9")
        val nextRequest = next.getJSONObject("request")
        assertEquals("msg-9", nextRequest.getString("before"))
        assertFalse(scheduleHistoryRequest("task-1", before = " ").getJSONObject("request").has("before"))
    }

    @Test
    fun parsesDeleteInactiveEnvelope() {
        assertEquals(0, parseScheduleDeleteInactiveEnvelope("""{"ok":true,"value":{"deleted":0}}""").deleted)
        assertEquals(3, parseScheduleDeleteInactiveEnvelope("""{"ok":true,"value":{"deleted":3}}""").deleted)
        assertEquals(2, parseScheduleDeleteInactiveEnvelope("""{"ok":true,"value":2}""").deleted)
        assertNull(parseScheduleDeleteInactiveEnvelope("""{"ok":true,"value":{"deleted":1}}""").error)
        val err = parseScheduleDeleteInactiveEnvelope("""{"ok":false,"error":{"code":"x","message":"Host 拒绝清除"}}""")
        assertEquals("Host 拒绝清除", err.error)
        val bare = parseScheduleDeleteInactiveEnvelope("""{"ok":false,"error":{}}""")
        assertEquals("清除任务失败，请稍后重试", bare.error)
        assertTrue(parseScheduleDeleteInactiveEnvelope("not-json").error != null)
        assertTrue(parseScheduleDeleteInactiveEnvelope("").error != null)
        assertFalse(scheduleHistoryPromptCanExpand(null))
        assertFalse(scheduleHistoryPromptCanExpand("  short prompt  "))
        assertTrue(scheduleHistoryPromptCanExpand("x".repeat(91)))
        assertFalse(scheduleHistoryPromptCanExpand("y".repeat(90)))
    }

    @Test
    fun parsesDeliveryLimitsAndFormatsInterval() {
        assertEquals(60, parseScheduleDeliveryLimits(org.json.JSONObject("""{"newSessionIntervalSeconds":60}"""))!!.newSessionIntervalSeconds)
        assertEquals(604800, parseScheduleDeliveryLimits(org.json.JSONObject("""{"newSessionIntervalSeconds":604800}"""))!!.newSessionIntervalSeconds)
        assertNull(parseScheduleDeliveryLimits(null))
        assertNull(parseScheduleDeliveryLimits("not-object"))
        assertNull(parseScheduleDeliveryLimits(org.json.JSONObject("""{}""")))
        assertNull(parseScheduleDeliveryLimits(org.json.JSONObject("""{"newSessionIntervalSeconds":0}""")))
        assertNull(parseScheduleDeliveryLimits(org.json.JSONObject("""{"newSessionIntervalSeconds":-5}""")))
        assertEquals("1 分钟", scheduleIntervalLabel(60))
        assertEquals("15 分钟", scheduleIntervalLabel(900))
        assertEquals("2 小时", scheduleIntervalLabel(7200))
        assertEquals("59 秒", scheduleIntervalLabel(59))
        assertEquals("未知", scheduleIntervalLabel(0))
    }

    @Test
    fun decidesAutomationLivePollOutcome() {
        assertEquals(AutomationLivePollOutcome.UNCHANGED, automationLivePollOutcome("t1", true, "t1"))
        assertEquals(AutomationLivePollOutcome.UNCHANGED, automationLivePollOutcome(null, true, null))
        assertEquals(AutomationLivePollOutcome.REFRESH, automationLivePollOutcome("t1", true, "t2"))
        assertEquals(AutomationLivePollOutcome.REFRESH, automationLivePollOutcome("t1", true, null))
        assertEquals(AutomationLivePollOutcome.REFRESH, automationLivePollOutcome(null, true, "t2"))
        assertEquals(AutomationLivePollOutcome.MISSING, automationLivePollOutcome("t1", false, null))
        assertEquals(AutomationLivePollOutcome.MISSING, automationLivePollOutcome(null, false, null))
    }

    @Test
    fun decidesAutoRefreshForFirstHistoryPageOnly() {
        assertTrue(shouldAutoRefreshScheduleHistory(0))
        assertTrue(shouldAutoRefreshScheduleHistory(1))
        assertTrue(shouldAutoRefreshScheduleHistory(20))
        assertFalse(shouldAutoRefreshScheduleHistory(21))
        assertFalse(shouldAutoRefreshScheduleHistory(40))
        assertTrue(shouldAutoRefreshScheduleHistory(5, pageLimit = 5))
        assertFalse(shouldAutoRefreshScheduleHistory(6, pageLimit = 5))
    }

    @Test
    fun filtersJobViewsBySearchQuery() {
        fun job(id: String, kind: String, label: String, status: String, progress: String? = null, detail: String? = null, exitCode: Int? = null) =
            NativeJobView(id, kind, label, status, progress, detail, exitCode)
        val views = listOf(
            job("job-1", "bash", "构建 APK", "running", progress = "2/4"),
            job("job-2", "run_code", "运行测试", "completed", detail = "全部通过"),
            job("job-3", "bash", "清理缓存", "failed", exitCode = 2),
        )
        assertEquals(views, filterJobViews(views, ""))
        assertEquals(views, filterJobViews(views, "  "))
        assertEquals(listOf(views[0]), filterJobViews(views, "构建"))
        assertEquals(listOf(views[0]), filterJobViews(views, "2/4"))
        assertEquals(listOf(views[1]), filterJobViews(views, "RUN_CODE"))
        assertEquals(listOf(views[1]), filterJobViews(views, "全部通过"))
        assertEquals(listOf(views[1]), filterJobViews(views, "已完成"))
        assertEquals(listOf(views[0]), filterJobViews(views, "运行中"))
        assertEquals(listOf(views[2]), filterJobViews(views, "已失败"))
        assertEquals(listOf(views[0], views[2]), filterJobViews(views, "bash"))
        assertTrue(filterJobViews(views, "missing").isEmpty())
    }
}
