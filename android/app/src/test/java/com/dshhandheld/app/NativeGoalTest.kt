package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeGoalTest {
    @Test
    fun parsesGoalGetForMissingActivePausedBlockedAndErrors() {
        val none = parseGoalGetEnvelope("""{"ok":true}""")
        assertTrue(none.ok)
        assertNull(none.goal)

        val active = parseGoalGetEnvelope(
            """{"ok":true,"value":{"id":"goal-1","revision":4,"objective":"对齐 Goal 功能","phase":"active","maxGoalRounds":10,"roundsStarted":2,"createdAt":100,"updatedAt":200,"activation":"armed"}}""",
        )
        assertTrue(active.ok)
        val goal = active.goal!!
        assertEquals("goal-1", goal.id)
        assertEquals(4L, goal.revision)
        assertEquals("对齐 Goal 功能", goal.objective)
        assertEquals("active", goal.phase)
        assertEquals(10, goal.maxGoalRounds)
        assertEquals(2, goal.roundsStarted)
        assertEquals("armed", goal.activation)

        val blocked = parseGoalGetEnvelope(
            """{"ok":true,"value":{"id":"goal-2","revision":1,"objective":"修复测试","phase":"blocked","maxGoalRounds":256,"roundsStarted":3,"blockedReason":{"code":"round-limit","message":"轮次已用尽"},"activation":"disarmed"}}""",
        ).goal!!
        assertEquals("round-limit", blocked.blockedCode)
        assertEquals("轮次已用尽", blocked.blockedMessage)
        assertNull(parseGoalGetEnvelope("""{"ok":true,"value":{"id":"x","phase":"active"}}""").goal)

        val error = parseGoalGetEnvelope("""{"ok":false,"error":{"code":"gateway/internal","message":"no current goal"}}""")
        assertFalse(error.ok)
        assertEquals("gateway/internal", error.errorCode)
        assertEquals("目标不存在或已清除，请刷新后重试。", goalErrorMessage(error.errorCode, error.errorMessage))
        assertFalse(parseGoalGetEnvelope("not-json").ok)
    }

    @Test
    fun parsesGoalMutationsAndPhaseActions() {
        val edited = parseGoalMutationEnvelope(
            """{"ok":true,"value":{"id":"goal-1","revision":5,"objective":"新目标","phase":"active","maxGoalRounds":10,"roundsStarted":2,"activation":"armed"}}""",
        )
        assertTrue(edited.ok)
        assertEquals("新目标", edited.goal!!.objective)
        assertEquals(5L, edited.goal!!.revision)

        val cleared = parseGoalMutationEnvelope("""{"ok":true,"value":{"id":"goal-1","revision":6}}""")
        assertTrue(cleared.ok)
        assertNull(cleared.goal)

        val stale = parseGoalMutationEnvelope("""{"ok":false,"error":{"code":"GOAL_STALE_REVISION","message":"stale"}}""")
        assertFalse(stale.ok)
        assertEquals("目标已更新，请刷新后重试。", goalErrorMessage(stale.errorCode, stale.errorMessage))

        val activeGoal = NativeGoalView("g", 1, "obj", "active", 10, 0, "", "", "armed", 0, 0)
        assertEquals("进行中的目标", goalPhaseLabel(activeGoal))
        assertTrue(goalCanPause(activeGoal))
        assertFalse(goalCanResume(activeGoal))
        assertEquals("第 0 / 10 轮", goalRoundLabel(activeGoal))

        val disarmed = activeGoal.copy(activation = "disarmed")
        assertEquals("待继续的目标", goalPhaseLabel(disarmed))
        assertFalse(goalCanPause(disarmed))
        assertTrue(goalCanResume(disarmed))

        val paused = activeGoal.copy(phase = "paused", activation = "disarmed")
        assertEquals("已暂停的目标", goalPhaseLabel(paused))
        assertTrue(goalCanResume(paused))

        val blocked = activeGoal.copy(phase = "blocked", activation = "disarmed", blockedCode = "round-limit", blockedMessage = "轮次已用尽")
        assertEquals("受阻的目标", goalPhaseLabel(blocked))
        assertTrue(goalCanResume(blocked))

        val complete = activeGoal.copy(phase = "complete")
        assertNull(goalPhaseLabel(complete))
    }

    @Test
    fun mapsGoalErrorsToChineseCopy() {
        assertEquals("目标已更新，请刷新后重试。", goalErrorMessage("GOAL_STALE_REVISION", "ignored"))
        assertEquals("目标不存在或已清除，请刷新后重试。", goalErrorMessage("GOAL_NOT_FOUND", null))
        assertEquals("当前会话已有未完成目标，请编辑、暂停或清除后再创建。", goalErrorMessage("GOAL_ALREADY_EXISTS", null))
        assertEquals("目标内容不能为空。", goalErrorMessage("GOAL_INVALID_OBJECTIVE", null))
        assertEquals("轮次上限无效，请填写正整数。", goalErrorMessage("GOAL_INVALID_MAX_ROUNDS", null))
        assertEquals("请至少修改目标内容或轮次上限。", goalErrorMessage("GOAL_INVALID_EDIT", null))
        assertEquals("当前目标状态不支持此操作，请刷新后重试。", goalErrorMessage("GOAL_INVALID_TRANSITION", null))
        assertEquals("当前会话的智能体未在运行，暂时无法修改目标。", goalErrorMessage("GOAL_AGENT_NOT_LIVE", null))
        assertEquals("目标状态损坏，无法读取或修改。", goalErrorMessage("GOAL_STATE_CORRUPT", null))
        assertEquals("目标操作失败：Host offline（gateway/internal）", goalErrorMessage("gateway/internal", "Host offline"))
        assertEquals("目标操作失败，请稍后重试。", goalErrorMessage(null, null))
    }

    @Test
    fun goalCanCompleteForNonCompletePhasesAndCreateRefEnvelope() {
        val active = NativeGoalView("g1", 1, "obj", "active", 10, 0, "", "", "armed", 0, 0)
        assertTrue(goalCanComplete(active))
        assertTrue(goalCanComplete(active.copy(phase = "paused", activation = "disarmed")))
        assertTrue(goalCanComplete(active.copy(phase = "blocked", activation = "disarmed")))
        assertFalse(goalCanComplete(active.copy(phase = "complete", activation = "disarmed")))
        assertFalse(goalCanComplete(null))

        val created = parseGoalMutationEnvelope("""{"ok":true,"value":{"ref":{"id":"g1","revision":1}}}""")
        assertTrue(created.ok)
        assertNull(created.goal)
    }

    @Test
    fun validatesAndParsesGoalMaxRoundsInput() {
        assertNull(goalMaxRoundsInputError(""))
        assertNull(goalMaxRoundsInputError("   "))
        assertNull(goalMaxRoundsInputError(" 256 "))
        assertEquals("轮次上限需为不小于 1 的整数。", goalMaxRoundsInputError("0"))
        assertEquals("轮次上限需为不小于 1 的整数。", goalMaxRoundsInputError("-3"))
        assertEquals("轮次上限需为不小于 1 的整数。", goalMaxRoundsInputError("abc"))
        assertEquals("轮次上限需为不小于 1 的整数。", goalMaxRoundsInputError("1.5"))
        assertEquals("轮次上限需为不小于 1 的整数。", goalMaxRoundsInputError("999999999999999999999"))
        assertNull(parseGoalMaxRoundsInput(""))
        assertEquals(256, parseGoalMaxRoundsInput(" 256 "))
        assertNull(parseGoalMaxRoundsInput("0"))
        assertNull(parseGoalMaxRoundsInput("abc"))
    }
}
