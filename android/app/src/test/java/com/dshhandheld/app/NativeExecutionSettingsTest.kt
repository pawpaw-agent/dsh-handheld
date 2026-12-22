package com.dshhandheld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeExecutionSettingsTest {
    @Test
    fun parsesOptionalPositiveIntegers() {
        assertEquals(OptionalPositiveInt(null, true), parseOptionalPositiveInt(""))
        assertEquals(OptionalPositiveInt(null, true), parseOptionalPositiveInt("   "))
        assertEquals(OptionalPositiveInt(1, true), parseOptionalPositiveInt("1"))
        assertEquals(OptionalPositiveInt(5, true), parseOptionalPositiveInt(" 5 "))
        assertEquals(OptionalPositiveInt(1000, true), parseOptionalPositiveInt("1000"))
        assertFalse(parseOptionalPositiveInt("0").valid)
        assertFalse(parseOptionalPositiveInt("-1").valid)
        assertFalse(parseOptionalPositiveInt("1.5").valid)
        assertFalse(parseOptionalPositiveInt("abc").valid)
        assertFalse(parseOptionalPositiveInt("99999999999999999999").valid)
        val zeroAllowed = parseOptionalPositiveInt("0", min = 0)
        assertTrue(zeroAllowed.valid)
        assertEquals(0, zeroAllowed.value)
        assertNull(parseOptionalPositiveInt("x").value)
    }
}
