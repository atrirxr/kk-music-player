package com.ran.kk_music_player

import com.ran.kk_music_player.ui.glass.SnowFieldMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnowFieldMathTest {

    @Test
    fun particleCountScalesWithScreenAreaAndClamps() {
        assertEquals(0, SnowFieldMath.particleCount(0f, 800f))
        assertEquals(40, SnowFieldMath.particleCount(400f, 850f))
        assertEquals(24, SnowFieldMath.particleCount(200f, 400f)) // 下限 0.6
        assertEquals(80, SnowFieldMath.particleCount(1200f, 2000f)) // 上限 2.0
    }

    @Test
    fun radiusAndSpeedIncreaseWithDepth() {
        val dp = 3f
        val far = SnowFieldMath.radiusPx(0.2f, dp)
        val mid = SnowFieldMath.radiusPx(0.5f, dp)
        val near = SnowFieldMath.radiusPx(0.9f, dp)
        assertTrue(far < mid && mid < near)
        assertTrue(SnowFieldMath.fallSpeedPx(0.2f, dp) < SnowFieldMath.fallSpeedPx(0.9f, dp))
    }

    @Test
    fun alphaCurveIsMonotonicWithinBandsAndBounded() {
        for (bandStart in listOf(0f, 0.4f, 0.75f)) {
            var prev = 0
            for (i in 0..10) {
                val a = SnowFieldMath.alpha(bandStart + i * 0.005f)
                assertTrue(a in 0..255)
                assertTrue(a >= prev)
                prev = a
            }
        }
    }

    @Test
    fun branchedCrystalHasTwoTwigPairs() {
        assertEquals(2, SnowFieldMath.twigs(true).size)
        assertEquals(1, SnowFieldMath.twigs(false).size)
    }
}
