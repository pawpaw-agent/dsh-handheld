package com.dshhandheld.app

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativePlanShareTest {
    @Test
    fun buildsPlanShareIntent() {
        val intent = planShareIntent("对齐计划", "# 详细计划\n- 步骤")
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals("对齐计划", intent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals("# 详细计划\n- 步骤", intent.getStringExtra(Intent.EXTRA_TEXT))
        val fallback = planShareIntent("  ", "plan body")
        assertEquals("计划", fallback.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals("plan body", fallback.getStringExtra(Intent.EXTRA_TEXT))
    }
}
