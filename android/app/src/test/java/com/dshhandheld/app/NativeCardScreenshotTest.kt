package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * Roborazzi 截图回归：记录/校验审批与提问卡片的 web 风格视觉。
 * 记录：./gradlew :app:recordRoborazziDebug
 * 校验：./gradlew :app:verifyRoborazziDebug（CI 用 -Proborazzi.test.verify=true）
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35])
class NativeCardScreenshotTest {
    // 容差 0.5%：吸收不同 CPU/Skia 版本的抗锯齿微小差异，布局/颜色/文案变化仍会触发失败。
    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f),
    )

    private val approval = JSONObject()
        .put("toolName", "bash")
        .put("reason", "escalate sandbox to danger-full-access: 验证原生审批卡片")
        .put(
            "displayReason",
            JSONObject()
                .put("en", "Run with full permissions: 验证原生审批卡片")
                .put("zh", "以完全权限运行命令：验证原生审批卡片"),
        )

    private val questions = JSONObject(
        """{"questions":[{"id":"q1","question":"原生提问卡片测试：请选择一个选项","header":"原生卡片测试","options":[{"label":"选项 A（Recommended）","description":"第一个测试选项"},{"label":"选项 B","description":"第二个测试选项"}]}]}""",
    )

    @Test
    fun approvalCard() {
        captureRoboImage("src/test/screenshots/approval_card.png", roborazziOptions = roborazziOptions) {
            DshMobileTheme(DshThemeMode.Light) {
                Column(
                    Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MobileApprovalTakeover(NativeInteraction("evt-1", "approval/request", approval), busy = false) {}
                }
            }
        }
    }

    @Test
    fun questionCard() {
        captureRoboImage("src/test/screenshots/question_card.png", roborazziOptions = roborazziOptions) {
            DshMobileTheme(DshThemeMode.Light) {
                Column(
                    Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MobileQuestionTakeover(NativeInteraction("evt-2", "user-questions/request", questions), busy = false) {}
                }
            }
        }
    }
}