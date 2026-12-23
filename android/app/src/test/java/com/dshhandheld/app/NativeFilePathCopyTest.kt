package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeFilePathCopyTest {
    @Test
    fun normalizesRelativePathsAgainstWorkspaceRoot() {
        assertEquals("/repo/src/a.kt", fileAbsoluteCopyPath("/repo", "src/a.kt"))
        assertEquals("C:\\work\\src\\a.kt", fileAbsoluteCopyPath("C:\\work", "src\\a.kt"))
        assertEquals("/repo/b.txt", fileAbsoluteCopyPath("/repo/", "./b.txt"))
        assertEquals("/a", fileAbsoluteCopyPath("/repo", "/a"))
        assertEquals("C:\\work\\a.kt", fileAbsoluteCopyPath("C:\\work", ".\\a.kt"))
        assertEquals("relative.txt", fileAbsoluteCopyPath("  ", "relative.txt"))
        assertEquals("relative.txt", fileAbsoluteCopyPath("", "  relative.txt  "))
        assertEquals("/repo", fileAbsoluteCopyPath("/repo", "  "))
        assertEquals("", fileAbsoluteCopyPath("", ""))
    }

    @Test
    fun keepsAbsolutePathsUnchanged() {
        assertEquals("/tmp/a.kt", fileAbsoluteCopyPath("/repo", "/tmp/a.kt"))
        assertEquals("C:\\tmp\\a.kt", fileAbsoluteCopyPath("/repo", "C:\\tmp\\a.kt"))
        assertEquals("C:/tmp/a.kt", fileAbsoluteCopyPath("/repo", "C:/tmp/a.kt"))
        assertEquals("\\\\server\\share\\a.kt", fileAbsoluteCopyPath("/repo", "\\\\server\\share\\a.kt"))
        assertEquals("/repo/a.kt", fileAbsoluteCopyPath("/home/u/ws", "/repo/a.kt"))
    }
}
