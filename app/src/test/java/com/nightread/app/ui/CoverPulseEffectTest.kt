package com.nightread.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverPulseEffectTest {

    @Test
    fun pulseScaleAndGlow_reachPeakAtMidCycleAndReturnToBaseline() {
        assertEquals(CoverPulseEffect.MIN_SCALE, CoverPulseEffect.pulseScale(0f), 0.0001f)
        assertEquals(CoverPulseEffect.MAX_SCALE, CoverPulseEffect.pulseScale(0.5f), 0.0001f)
        assertEquals(CoverPulseEffect.MIN_SCALE, CoverPulseEffect.pulseScale(1f), 0.0001f)

        assertEquals(CoverPulseEffect.MIN_GLOW_ALPHA, CoverPulseEffect.glowAlpha(0f), 0.0001f)
        assertEquals(CoverPulseEffect.MAX_GLOW_ALPHA, CoverPulseEffect.glowAlpha(0.5f), 0.0001f)
        assertEquals(CoverPulseEffect.MIN_GLOW_ALPHA, CoverPulseEffect.glowAlpha(1f), 0.0001f)
    }

    @Test
    fun glintProgress_isActiveOnlyNearPeakAndMonotonicallySweepsAcrossPeak() {
        assertTrue(CoverPulseEffect.glintProgress(0f) < 0f)
        assertTrue(CoverPulseEffect.glintProgress(0.25f) < 0f)
        assertTrue(CoverPulseEffect.glintProgress(CoverPulseEffect.GLINT_START_PHASE - 0.01f) < 0f)
        assertTrue(CoverPulseEffect.glintProgress(CoverPulseEffect.GLINT_END_PHASE + 0.01f) < 0f)
        assertTrue(CoverPulseEffect.glintProgress(0.95f) < 0f)

        val start = CoverPulseEffect.glintProgress(CoverPulseEffect.GLINT_START_PHASE)
        val atPeak = CoverPulseEffect.glintProgress(0.5f)
        val end = CoverPulseEffect.glintProgress(CoverPulseEffect.GLINT_END_PHASE)

        assertEquals(0f, start, 0.0001f)
        assertTrue(atPeak in 0.3f..0.6f)
        assertEquals(1f, end, 0.0001f)

        // Ensure glint only occurs while cover is close to maximum scale (>= 85% of amplitude)
        assertTrue(CoverPulseEffect.normalizedWave(CoverPulseEffect.GLINT_START_PHASE) >= 0.85f)
        assertTrue(CoverPulseEffect.normalizedWave(CoverPulseEffect.GLINT_END_PHASE) >= 0.78f)
    }

    @Test
    fun glintEnvelope_fadesSmoothlyAtEdgesAndPeaksInCenter() {
        assertEquals(0f, CoverPulseEffect.glintEnvelope(-0.1f), 0.0001f)
        assertEquals(0f, CoverPulseEffect.glintEnvelope(0f), 0.0001f)
        assertEquals(1f, CoverPulseEffect.glintEnvelope(0.5f), 0.0001f)
        assertEquals(0f, CoverPulseEffect.glintEnvelope(1f), 0.0001f)
        assertEquals(0f, CoverPulseEffect.glintEnvelope(1.2f), 0.0001f)
    }
}
