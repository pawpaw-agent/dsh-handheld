package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 隐藏输入框差异计算（终端快速键入不重复前缀、退格与输入法替换正确）。 */
class NativeTerminalInputTest {
    @Test fun appendSendsOnlySuffix() {
        assertEquals(TerminalInputDelta(0, "c"), terminalInputDelta("ab", "abc"))
        assertEquals(TerminalInputDelta(0, "echo ok"), terminalInputDelta("", "echo ok"))
        assertEquals(TerminalInputDelta(0, ""), terminalInputDelta("abc", "abc"))
    }

    @Test fun backspaceDeletesTrailingCodePoints() {
        assertEquals(TerminalInputDelta(1, ""), terminalInputDelta("echo", "ech"))
        assertEquals(TerminalInputDelta(3, ""), terminalInputDelta("echo", "e"))
        assertEquals(TerminalInputDelta(1, ""), terminalInputDelta("a\uD83D\uDE00", "a"))
    }

    @Test fun imeReplacementDeletesThenAdds() {
        assertEquals(TerminalInputDelta(2, "he"), terminalInputDelta("teh", "the"))
        assertEquals(TerminalInputDelta(1, "你好"), terminalInputDelta("a", "你好"))
    }

    @Test fun chineseCommitAppendsAndPreservesExistingBuffer() {
        assertEquals(TerminalInputDelta(0, "你好"), terminalInputDelta("echo ", "echo 你好"))
        assertEquals(TerminalInputDelta(2, ""), terminalInputDelta("你好", ""))
    }

    @Test fun sentinelBufferAppendsWithoutDuplicatingPrefix() {
        val sentinel = " "
        val typed = terminalInputAction(sentinel, " e")
        assertEquals(TerminalInputAction(0, "e", " e", false), typed)
        // 快速输入时即使一次到达多字符，也只发新增后缀
        val burst = terminalInputAction(typed.nextBuffer, " echo ok")
        assertEquals(TerminalInputAction(0, "cho ok", " echo ok", false), burst)
    }

    @Test fun sentinelBackspaceHandlesBufferAndExternalInput() {
        val sentinel = " "
        // 删除缓冲中的字符
        val del = terminalInputAction(" echo", " ech")
        assertEquals(TerminalInputAction(1, "", " ech", false), del)
        // 删到只剩哨兵：只发用户字符数的 DEL
        val clearUser = terminalInputAction(" echo", sentinel)
        assertEquals(TerminalInputAction(4, "", sentinel, false), clearUser)
        // 缓冲只剩哨兵时再退格：发给外部写入（粘贴等）的 1 个 DEL，并恢复哨兵
        val extra = terminalInputAction(sentinel, "")
        assertEquals(TerminalInputAction(1, "", sentinel, true), extra)
    }

    @Test fun imeReplacementRestoresSentinelWithoutPrefixDuplication() {
        // 输入法把缓冲替换为不带哨兵的文本
        val action = terminalInputAction(" ", "你好")
        assertEquals(TerminalInputAction(0, "你好", " 你好", true), action)
        // 输入法一次清空整个缓冲：删除用户字符 + 1 个外部字符，恢复哨兵
        val cleared = terminalInputAction(" echo", "")
        assertEquals(TerminalInputAction(5, "", " ", true), cleared)
    }

    @Test fun bracketedPasteFramesKeepMarkersAcrossChunks() {
        assertEquals(listOf("\u001b[200~abc\rdef\u001b[201~"), terminalPasteFrames("\u001b[200~abc\rdef\u001b[201~"))
        assertEquals(
            listOf("\u001b[200~xxxxx", "xxxxx\u001b[201~"),
            terminalPasteFrames("\u001b[200~xxxxxxxxxx\u001b[201~", 5),
        )
        assertEquals(listOf("\u001b[200~abc", "def\u001b[201~"), terminalPasteFrames("\u001b[200~abcdef\u001b[201~", 3))
        assertEquals(listOf("\u001b[200~\u001b[201~"), terminalPasteFrames("\u001b[200~\u001b[201~"))
        assertEquals(listOf("ab", "cd", "ef"), terminalPasteFrames("abcdef", 2))
        assertTrue(terminalPasteFrames("").isEmpty())
        assertEquals(listOf("abc"), terminalPasteFrames("abc"))
    }

    @Test fun mapsMouseWheelButtonCodes() {
        assertEquals(64, terminalMouseWheelButton(true))
        assertEquals(65, terminalMouseWheelButton(false))
    }

    @Test fun plansTerminalReconnectAndWatchBackoff() {
        assertEquals(5, TERMINAL_MAX_AUTO_RECONNECT)
        assertEquals(1_000L, terminalReconnectDelayMs(1))
        assertEquals(2_500L, terminalReconnectDelayMs(2))
        assertEquals(5_000L, terminalReconnectDelayMs(3))
        assertEquals(5_000L, terminalReconnectDelayMs(5))
        assertEquals(12, TERMINAL_WATCH_MAX_RETRIES)
        assertEquals(2_000L, terminalWatchRetryDelayMs(1))
        assertEquals(4_000L, terminalWatchRetryDelayMs(2))
        assertEquals(8_000L, terminalWatchRetryDelayMs(3))
        assertEquals(15_000L, terminalWatchRetryDelayMs(4))
        assertEquals(15_000L, terminalWatchRetryDelayMs(12))
    }
}
