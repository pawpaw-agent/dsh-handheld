package com.dshhandheld.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * 流式 Markdown 回归：异步重解析期间必须保留上一版内容，不能回到 Loading 空状态
 * （否则每个 assistant-stream chunk 都会让整段内容消失/闪一下）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35])
class NativeMarkdownStreamingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasText(needle: String): Boolean =
        composeRule.onAllNodesWithText(needle, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun updatingMarkdownRetainsPreviousContentDuringAsyncReparse() {
        var content by mutableStateOf("old-stream-marker")
        composeRule.setContent {
            DshMobileTheme { MobileMarkdown(content) }
        }
        composeRule.waitUntil(5_000) { hasText("old-stream-marker") }

        // Large replacement so Default-dispatcher parsing cannot complete in the same frame.
        val huge = buildString {
            append("new-stream-marker\n\n")
            repeat(1_500) { i -> append("段落 $i ").append("内容内容内容内容内容内容\n\n") }
        }
        composeRule.runOnUiThread { content = huge }
        composeRule.waitForIdle()

        // retainState=true: either old content remains visible while parsing or new content already rendered.
        // retainState=false: updateInput() flips StateFlow to Loading (empty Box), so neither marker exists.
        assertTrue("Markdown blanked while re-parsing", hasText("old-stream-marker") || hasText("new-stream-marker"))
    }

    @Test
    fun streamingMarkdownAppendsIncrementallyAndResetsOnNonPrefixUpdate() {
        var content by mutableStateOf("stream-first")
        composeRule.setContent {
            DshMobileTheme { MobileMarkdown(content, streaming = true) }
        }
        composeRule.waitUntil(5_000) { hasText("stream-first") }

        // append-only 更新走 StreamingMarkdownState.append，只解析不稳定尾部。
        composeRule.runOnUiThread { content = "stream-first stream-second" }
        composeRule.waitUntil(5_000) { hasText("stream-second") }

        // 重连/回退导致内容不是前缀时，重建 streaming 状态而不是把旧文本残留拼到新文本前。
        composeRule.runOnUiThread { content = "reset-marker" }
        composeRule.waitUntil(5_000) { hasText("reset-marker") }
        composeRule.waitForIdle()
        assertTrue("stale stream text survived reset", !hasText("stream-first") && !hasText("stream-second"))
    }
}
