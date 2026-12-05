package com.kamispeed.container

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AbiCheckerTest {

    @Test
    fun detects32BitOnlyGuestOn64BitOnlyDevice() {
        val res = AbiChecker.evaluateAbis(
            guestAbis = setOf("armeabi-v7a"),
            hostIs64Bit = true,
            supported64 = listOf("arm64-v8a"),
            supported32 = emptyList(),
        )
        assertFalse(res.compatible)
        assertEquals(AbiWarningType.GUEST_32BIT_ON_64BIT_ONLY_DEVICE, res.warningType)
    }

    @Test
    fun allowsUniversalApkOnAnyDevice() {
        val res = AbiChecker.evaluateAbis(
            guestAbis = setOf("arm64-v8a", "armeabi-v7a"),
            hostIs64Bit = true,
            supported64 = listOf("arm64-v8a"),
            supported32 = emptyList(),
        )
        assertTrue(res.compatible)
        assertEquals(AbiWarningType.NONE, res.warningType)
    }

    @Test
    fun allowsPureJavaAppWithNoNativeLibs() {
        val res = AbiChecker.evaluateAbis(
            guestAbis = emptySet(),
            hostIs64Bit = true,
            supported64 = listOf("arm64-v8a"),
            supported32 = emptyList(),
        )
        assertTrue(res.compatible)
        assertEquals(AbiWarningType.NO_NATIVE_LIBS, res.warningType)
    }
}
