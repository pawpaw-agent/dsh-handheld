package com.dshhandheld.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35])
class NativeChangesReviewUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun hasText(needle: String): Boolean =
        composeRule.onAllNodesWithText(needle, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent { DshMobileTheme { content() } }
    }

    private val textDiff = ChangesDiff.Text(
        path = "a.kt",
        display = "a.kt",
        before = true,
        after = true,
        coarse = false,
        hunks = listOf(
            DiffHunk(10, 3, 10, 4, listOf(" keep", "-old", "+new", "+added")),
        ),
    )

    @Test
    fun unifiedDiffShowsHunkHeaderLineNumbersAndCode() {
        show { ChangesDiffView(diff = textDiff, split = false, wrap = true) }
        composeRule.waitUntil(5_000) { hasText("added") }
        assertTrue(hasText("keep"))
        assertTrue(hasText("old"))
        assertTrue(hasText("new"))
        assertTrue(hasText("@@ -10,3 +10,4 @@"))
        assertTrue(hasText("11"))
    }

    @Test
    fun splitDiffShowsBothSidesAndNotes() {
        val created = textDiff.copy(before = false, coarse = true)
        show { ChangesDiffView(diff = created, split = true, wrap = true) }
        composeRule.waitUntil(5_000) { hasText("added") }
        assertTrue(hasText("本轮新建的文件"))
        assertTrue(hasText("逐行对比超时，按整个文件替换显示"))
        assertTrue(hasText("old"))
        assertTrue(hasText("new"))
    }

    @Test
    fun binaryAndOversizedShowMessages() {
        show { ChangesDiffView(diff = ChangesDiff.Binary("a.bin", "a.bin"), split = false, wrap = true) }
        composeRule.waitUntil(5_000) { hasText("二进制文件，无法显示改动") }
        assertFalse(hasText("@@"))
    }
}
