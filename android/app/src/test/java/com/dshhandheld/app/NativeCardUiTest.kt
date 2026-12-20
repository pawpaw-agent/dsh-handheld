package com.dshhandheld.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * JVM 运行的 Compose 交互回归：真实渲染审批/提问卡片，校验点击与 $events/result 的 JSON 编码。
 * 运行：./gradlew :app:testDebugUnitTest --tests com.dshhandheld.app.NativeCardUiTest
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35])
class NativeCardUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun approvalRequest(
        reason: String = "escalate sandbox to danger-full-access",
        toolName: String = "bash",
        displayReason: JSONObject? = null,
    ) = JSONObject().put("toolName", toolName).put("reason", reason).apply {
        displayReason?.let { put("displayReason", it) }
    }

    private fun questionRequest(spec: String) = JSONObject(spec)

    @Test
    fun approvalCard_allowOnce_emitsAllowedOnce() {
        var answer: String? = null
        composeRule.setContent {
            DshMobileTheme {
                MobileApprovalTakeover(NativeInteraction("evt-1", "approval/request", approvalRequest()), busy = false) { answer = it }
            }
        }
        composeRule.onNodeWithText("等待审批").assertIsDisplayed()
        composeRule.onNodeWithText("运行命令").assertIsDisplayed()
        composeRule.onNodeWithText("允许一次").assertIsDisplayed()
        composeRule.onNodeWithTag("approval-allow").performClick()
        composeRule.waitForIdle()
        assertEquals("\"allowed-once\"", answer)
    }

    @Test
    fun approvalCard_prefersLocalizedDisplayReasonOverEnglishReason() {
        var answer: String? = null
        val request = approvalRequest(
            reason = "escalate sandbox to danger-full-access",
            displayReason = JSONObject()
                .put("en", "Run with full permissions")
                .put("zh", "以完全权限运行命令"),
        )
        composeRule.setContent {
            DshMobileTheme {
                MobileApprovalTakeover(NativeInteraction("evt-1b", "approval/request", request), busy = false) { answer = it }
            }
        }
        composeRule.onNodeWithText("等待审批").assertIsDisplayed()
        composeRule.onNodeWithText("以完全权限运行命令").assertIsDisplayed()
        composeRule.onNodeWithText("运行命令").assertIsDisplayed()
        composeRule.onNodeWithText("escalate sandbox to danger-full-access").assertDoesNotExist()
        composeRule.onNodeWithText("Run with full permissions").assertDoesNotExist()
        composeRule.onNodeWithTag("approval-allow").performClick()
        composeRule.waitForIdle()
        assertEquals("\"allowed-once\"", answer)
    }

    @Test
    fun approvalCard_reject_emitsRejected() {
        var answer: String? = null
        composeRule.setContent {
            DshMobileTheme {
                MobileApprovalTakeover(NativeInteraction("evt-2", "approval/request", approvalRequest("deny me")), busy = false) { answer = it }
            }
        }
        composeRule.onNodeWithText("deny me").assertIsDisplayed()
        composeRule.onNodeWithTag("approval-reject").performClick()
        composeRule.waitForIdle()
        assertEquals("\"rejected\"", answer)
    }

    @Test
    fun questionCard_singleSelect_emitsChosenOption() {
        var submitted: String? = null
        val request = questionRequest(
            """{"questions":[{"id":"q1","question":"请选择一个选项","header":"卡片测试","options":[{"label":"选项 A","description":"第一个"},{"label":"选项 B","description":"第二个"}]}]}""",
        )
        composeRule.setContent {
            DshMobileTheme {
                MobileQuestionTakeover(NativeInteraction("evt-3", "user-questions/request", request), busy = false) { submitted = it }
            }
        }
        composeRule.onNodeWithText("需要你的回答").assertIsDisplayed()
        composeRule.onNodeWithText("卡片测试").assertIsDisplayed()
        composeRule.onNodeWithText("请选择一个选项").assertIsDisplayed()
        composeRule.onNodeWithText("选项 A").assertIsDisplayed()
        composeRule.onNodeWithTag("question-option-q1-0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("question-submit").performClick()
        composeRule.waitForIdle()
        val answer = JSONObject(submitted!!).getJSONArray("answers").getJSONObject(0)
        assertEquals("q1", answer.getString("id"))
        assertEquals(1, answer.getJSONArray("selected").length())
        assertEquals("选项 A", answer.getJSONArray("selected").getString(0))
    }

    @Test
    fun questionCard_multiSelect_emitsAllChosenOptions() {
        var submitted: String? = null
        val request = questionRequest(
            """{"questions":[{"id":"q1","question":"多选","multiSelect":true,"options":[{"label":"选项 A"},{"label":"选项 B"}]}]}""",
        )
        composeRule.setContent {
            DshMobileTheme {
                MobileQuestionTakeover(NativeInteraction("evt-4", "user-questions/request", request), busy = false) { submitted = it }
            }
        }
        composeRule.onNodeWithTag("question-option-q1-0").performClick()
        composeRule.onNodeWithTag("question-option-q1-1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("question-submit").performClick()
        composeRule.waitForIdle()
        val selected = JSONObject(submitted!!).getJSONArray("answers").getJSONObject(0).getJSONArray("selected")
        assertEquals(2, selected.length())
        assertEquals("选项 A", selected.getString(0))
        assertEquals("选项 B", selected.getString(1))
    }

    @Test
    fun questionCard_freeText_emitsCustomAnswer() {
        var submitted: String? = null
        val request = questionRequest(
            """{"questions":[{"id":"q1","question":"请填写回答","detail":"自由文本"}]}""",
        )
        composeRule.setContent {
            DshMobileTheme {
                MobileQuestionTakeover(NativeInteraction("evt-5", "user-questions/request", request), busy = false) { submitted = it }
            }
        }
        composeRule.onNodeWithTag("question-custom-q1").performTextInput("自定义回答")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("question-submit").performClick()
        composeRule.waitForIdle()
        val answer = JSONObject(submitted!!).getJSONArray("answers").getJSONObject(0)
        assertEquals("q1", answer.getString("id"))
        assertEquals("自定义回答", answer.getString("custom"))
        assertEquals(0, answer.getJSONArray("selected").length())
    }

    @Test
    fun approvalCard_disabledUntilAnswer_doesNotEmitWithoutClick() {
        var answer: String? = null
        composeRule.setContent {
            DshMobileTheme {
                MobileApprovalTakeover(NativeInteraction("evt-6", "approval/request", approvalRequest()), busy = false) { answer = it }
            }
        }
        composeRule.waitForIdle()
        assertNull(answer)
    }
}