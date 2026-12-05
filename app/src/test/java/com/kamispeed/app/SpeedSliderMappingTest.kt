package com.kamispeed.app

import com.kamispeed.app.data.SpeedSliderMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedSliderMappingTest {

    @Test
    fun keyBoundariesMapAccurately() {
        assertEquals(0.1f, SpeedSliderMapping.progressToSpeed(0), 0.01f)
        assertEquals(1.0f, SpeedSliderMapping.progressToSpeed(250), 0.01f)
        assertEquals(20.0f, SpeedSliderMapping.progressToSpeed(750), 0.01f)
        assertEquals(50.0f, SpeedSliderMapping.progressToSpeed(1000), 0.01f)

        assertEquals(0, SpeedSliderMapping.speedToProgress(0.1f))
        assertEquals(250, SpeedSliderMapping.speedToProgress(1.0f))
        assertEquals(750, SpeedSliderMapping.speedToProgress(20.0f))
        assertEquals(1000, SpeedSliderMapping.speedToProgress(50.0f))
    }

    @Test
    fun mappingIsMonotonicAndClamped() {
        var prev = 0f
        for (p in 0..1000 step 10) {
            val s = SpeedSliderMapping.progressToSpeed(p)
            assertTrue("Expected $s >= $prev at p=$p", s >= prev)
            prev = s
        }
        assertEquals(0.1f, SpeedSliderMapping.progressToSpeed(-50), 0.01f)
        assertEquals(50.0f, SpeedSliderMapping.progressToSpeed(9999), 0.01f)
    }
}
