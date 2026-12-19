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
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** 工具调用行视觉回归：程序头/子调用/直接工具行的标签、图标、路径链接、嵌套与卡片（浅/深色）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35], qualifiers = "w360dp-h1300dp-mdpi")
class NativeChatToolRowsScreenshotTest {
    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f),
    )
    private val cwd = "/home/xsj/Documents/deepseek-harness/default-workspace/dsh-handheld"
    private val home = "/home/xsj"

    private val readSub = ChatSubCall(
        callId = "read-1",
        name = "read",
        argsJson = """{"file_path":"/home/xsj/.dsh/attachments/v1/files/fb/fbb85d237119914bd168/ui-test-file.txt"}""",
        result = "<path>/home/xsj/.dsh/attachments/v1/files/fb/fbb85d237119914bd168/ui-test-file.txt</path>\n<type>file</type>\n<content>\nhello from dsh-handheld attachment test\nline two\n</content>",
        done = true,
    )
    private val readImageSub = ChatSubCall(
        callId = "image-1",
        name = "read_image",
        argsJson = """{"file_path":"/home/xsj/.dsh/attachments/v1/files/fb/fbb85d237119914bd168/image.png"}""",
        done = true,
    )
    private val writeSub = ChatSubCall(
        callId = "write-1",
        name = "write",
        argsJson = """{"file_path":"/home/xsj/Documents/deepseek-harness/default-workspace/dsh-handheld/src/Main.kt","content":"val message = 1"}""",
        result = "written",
        done = true,
    )

    private fun programRow(description: String, subs: List<ChatSubCall>): ChatRow {
        val args = JSONObject()
            .put("description", description)
            .put("code", "const r = await tools.bash({ description: \"List files\", command: \"ls -la\" });\ninspect(r);")
            .toString()
        return ChatRow(
            key = "tool:program-" + description,
            seq = 1,
            kind = ChatRowKind.Tool,
            turn = 1,
            toolName = "run_code",
            toolArgs = args,
            toolCallId = "program-" + description,
            toolDone = true,
            subCalls = subs,
        )
    }

    private fun directRow(key: String, name: String, args: String, result: String = ""): ChatRow = ChatRow(
        key = "tool:" + key,
        seq = 2,
        kind = ChatRowKind.Tool,
        turn = 1,
        toolName = name,
        toolArgs = args,
        toolCallId = key,
        toolDone = true,
        toolResult = result,
    )

    @Composable
    private fun PreviewBody() {
        val mixed = programRow("Capture web chat and inspect tool row DOM", listOf(writeSub, readSub, readImageSub))
        val reads = programRow("Read attached test text file", listOf(readSub, readImageSub))
        val directRead = directRow("direct-read", "read", """{"file_path":"/home/xsj/.dsh/attachments/v1/files/fb/fbb85d237119914bd168/ui-test-file.txt"}""", readSub.result)
        val directWrite = directRow("direct-write", "write", """{"file_path":"/home/xsj/Documents/deepseek-harness/default-workspace/dsh-handheld/src/Main.kt","content":"val message = 1"}""", "written")
        val directImage = directRow("direct-image", "read_image", """{"file_path":"/home/xsj/.dsh/attachments/v1/files/fb/fbb85d237119914bd168/image.png"}""", "")
        val sourceRow = programRow("Run source code row", emptyList())
        Column(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase).padding(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChatToolRootRow(activity = null, sessionId = "s", row = mixed, cwd = cwd, home = home)
            ChatToolRootRow(activity = null, sessionId = "s", row = reads, cwd = cwd, home = home)
            ChatToolRootRow(activity = null, sessionId = "s", row = directRead, cwd = cwd, home = home)
            ChatToolRootRow(activity = null, sessionId = "s", row = directWrite, cwd = cwd, home = home)
            ChatToolRootRow(activity = null, sessionId = "s", row = directImage, cwd = cwd, home = home)
            ToolSourceCodeRow(row = sourceRow, running = false, initialExpanded = true)
            ToolSubCallRow(activity = null, sessionId = "s", sub = readSub, cwd = cwd, home = home, onOpenFile = {}, onOpenUrl = {}, initialExpanded = true)
        }
    }

    @Test
    fun toolRowsLight() {
        captureRoboImage("src/test/screenshots/tool_rows_light.png", roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                DshMobileTheme(DshThemeMode.Light) { PreviewBody() }
            }
        }
    }

    @Test
    fun toolRowsDark() {
        captureRoboImage("src/test/screenshots/tool_rows_dark.png", roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                DshMobileTheme(DshThemeMode.Dark) { PreviewBody() }
            }
        }
    }
}
