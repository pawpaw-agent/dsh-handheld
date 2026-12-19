package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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

/** Markdown 图片失败/无上下文回退（web imageAlt = tertiary 斜体；失败时「图片无法预览 · alt」）与图片段拆分排版。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35], qualifiers = "w360dp-h900dp-mdpi")
class NativeMarkdownImagesScreenshotTest {
    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f),
    )

    private val sample = """
截图说明：

![思考过程中文译文](/tmp/cot-expanded2.png)
![查看原文/加载指示](/tmp/cot-original.png)
![设置中的思考过程翻译](/tmp/cot-settings2.png)

已提交基线。
""".trimIndent()

    private val failedContext = MarkdownImageContext(
        activity = null,
        sessionId = "session-visual",
        cwd = "/tmp",
        home = "/tmp",
        onOpenImage = { _, _ -> },
    )

    private fun capture(name: String, dark: Boolean) {
        captureRoboImage("src/test/screenshots/$name", roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                DshMobileTheme(if (dark) DshThemeMode.Dark else DshThemeMode.Light) {
                    Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp)) {
                        MobileMarkdown(sample, imageContext = failedContext)
                        MobileMarkdown(
                            "紧凑模式：\n\n![截图一](/tmp/a.png)\n![截图二](/tmp/b.png)",
                            compact = true,
                            imageContext = null,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun imageFallbackLight() = capture("markdown_images_light.png", dark = false)

    @Test
    fun imageFallbackDark() = capture("markdown_images_dark.png", dark = true)
}
