package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** 思考过程机器翻译 UI 基线：紧凑 Markdown + 工具栏三态（译文/原文加载/失败重试）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35], qualifiers = "w360dp-h1100dp-mdpi")
class NativeCotTranslationScreenshotTest {
    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f),
    )
    private val translated = "现在修改 NativeMobileChatScreen 的 cot 配置状态，传递给 ChatReasoningRow，并用翻译逻辑和精简标记重写。\n\n- 列表一\n- 列表二\n\n这是 **加粗** 与 行内代码 的紧凑排版。"
    private val original = "Now modify NativeMobileChatScreen for cot config state, pass to ChatReasoningRow, and rewrite ChatReasoningRow with translation logic & compact markdown.\n\n- Item one\n- Item two"

    @Composable
    private fun PreviewBody() {
        Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.padding(start = 22.dp)) {
                ReasoningTranslationToolbar(pending = false, failed = false, showOriginal = false, onToggleOriginal = {}, onRetry = {})
                MobileMarkdown(text = translated, compact = true)
            }
            Column(Modifier.padding(start = 22.dp)) {
                // 截图基线不含无限旋转的 pending spinner（运行中 spinner 由模拟器验证）；此处为原文态。
                ReasoningTranslationToolbar(pending = false, failed = false, showOriginal = true, onToggleOriginal = {}, onRetry = {})
                MobileMarkdown(text = original, compact = true)
            }
            Column(Modifier.padding(start = 22.dp)) {
                ReasoningTranslationToolbar(pending = false, failed = true, showOriginal = true, onToggleOriginal = {}, onRetry = {})
                MobileMarkdown(text = original, compact = true)
            }
        }
    }

    @Test
    fun cotReasoningLight() {
        captureRoboImage("src/test/screenshots/cot_reasoning_light.png", roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                DshMobileTheme(DshThemeMode.Light) { PreviewBody() }
            }
        }
    }

    @Test
    fun cotReasoningDark() {
        captureRoboImage("src/test/screenshots/cot_reasoning_dark.png", roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                DshMobileTheme(DshThemeMode.Dark) { PreviewBody() }
            }
        }
    }
}
