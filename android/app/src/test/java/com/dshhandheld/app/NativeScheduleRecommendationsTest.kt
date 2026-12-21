package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeScheduleRecommendationsTest {
    @Test
    fun recommendationTemplatesAreCompleteAndUnique() {
        assertEquals(8, SCHEDULE_RECOMMENDATIONS.size)
        assertEquals(8, SCHEDULE_RECOMMENDATIONS.map { it.title }.toSet().size)
        SCHEDULE_RECOMMENDATIONS.forEach { rec ->
            assertTrue(rec.title.isNotBlank())
            assertTrue(rec.description.isNotBlank())
            assertTrue(rec.schedule.isNotBlank())
            assertTrue(rec.prompt.length > 30)
            assertTrue(rec.prompt.contains("「" + rec.title + "」"))
            assertTrue(rec.prompt.contains("自动化任务"))
        }
        assertEquals("每日简报", SCHEDULE_RECOMMENDATIONS.first().title)
        assertEquals("一周运动计划", SCHEDULE_RECOMMENDATIONS.last().title)
        assertTrue(SCHEDULE_RECOMMENDATIONS.any { it.prompt.contains("创建前先问我") })
    }
}
