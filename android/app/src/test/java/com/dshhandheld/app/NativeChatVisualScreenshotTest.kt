package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** 会话页视觉回归：Markdown 排版、代码块工具栏、文件卡、Turn 尾操作行（浅/深色）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35], qualifiers = "w360dp-h1100dp-mdpi")
class NativeChatVisualScreenshotTest {
    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f),
    )

    private val markdownSample = """
# 标题一

正文段落，包含 **加粗**、`inline code` 与 [链接](https://example.com)。

- 列表项一
- 列表项二

> 引用内容

| 列 A | 列 B | 列 C |
|---|---|---|
| 1 | 2 | 3 |

```kotlin
fun main() {
    println("Hello, World!")
}
```
""".trimIndent()

    private val longCode = "val message = \"${"x".repeat(120)}\" // 用来验证自动换行 / 横向滚动切换"

    @Test
    fun markdownLight() {
        captureRoboImage("src/test/screenshots/chat_markdown_light.png", roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
            DshMobileTheme(DshThemeMode.Light) {
                Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp)) {
                    MobileMarkdown(markdownSample)
                }
            }
            }
        }
    }

    @Test
    fun markdownDark() {
        captureRoboImage("src/test/screenshots/chat_markdown_dark.png", roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
            DshMobileTheme(DshThemeMode.Dark) {
                Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp)) {
                    MobileMarkdown(markdownSample)
                }
            }
            }
        }
    }

    @Test
    fun codeBlockWrappedAndUnwrappedLight() {
        captureRoboImage("src/test/screenshots/chat_codeblock_light.png", roborazziOptions = roborazziOptions) {
            DshMobileTheme(DshThemeMode.Light) {
                Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val style = TextStyle(fontFamily = DshCodeFontFamily, fontSize = 12.sp, lineHeight = 19.sp)
                    ChatCodeBlock(code = longCode, language = "kotlin", style = style, forcedWrapped = true)
                    ChatCodeBlock(code = longCode, language = "kotlin", style = style, forcedWrapped = false)
                    ChatCodeBlock(code = "plain text without language", language = null, style = style)
                }
            }
        }
    }

    @Test
    fun chatAttachmentsAndTurnActionsLight() {
        captureRoboImage("src/test/screenshots/chat_attachments_light.png", roborazziOptions = roborazziOptions) {
            DshMobileTheme(DshThemeMode.Light) {
                Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChatFileCard(NativeFileAttachment("ui-test-file.txt", 49))
                    ChatFileCard(NativeFileAttachment("report.pdf", 2_400_000))
                    ChatTurnActionsRow(
                        tail = ChatTurnTail(turn = 1, anchorRowKey = "a1", text = "final answer", usageTotal = 21000, time = 0L, branchable = true),
                        onCopy = {}, onBranch = {}, onBranchUnavailable = {}, onFeedback = {},
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    )
                    ChatTurnActionsRow(
                        tail = ChatTurnTail(turn = 2, anchorRowKey = "a0", text = "older answer", usageTotal = 19600, time = 0L, branchable = false),
                        onCopy = {}, onBranch = {}, onBranchUnavailable = {}, onFeedback = {},
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    )
                }
            }
        }
    }

    @Test
    fun chatAttachmentsAndTurnActionsDark() {
        captureRoboImage("src/test/screenshots/chat_attachments_dark.png", roborazziOptions = roborazziOptions) {
            DshMobileTheme(DshThemeMode.Dark) {
                Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChatFileCard(NativeFileAttachment("ui-test-file.txt", 49))
                    ChatFileCard(NativeFileAttachment("report.pdf", 2_400_000))
                    ChatTurnActionsRow(
                        tail = ChatTurnTail(turn = 1, anchorRowKey = "a1", text = "final answer", usageTotal = 21000, time = 0L, branchable = true),
                        onCopy = {}, onBranch = {}, onBranchUnavailable = {}, onFeedback = {},
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    )
                }
            }
        }
    }
}
