package com.transcoder.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull

class ProgressTest {
    @Test fun fraction() {
        assertEquals(0.5f, progressFraction(5000, 10000))
        assertEquals(1f, progressFraction(20000, 10000))
        assertEquals(0f, progressFraction(-1, 10000))
    }

    @Test fun fractionUnknownDuration() {
        assertNull(progressFraction(5000, null))
        assertNull(progressFraction(5000, 0))
    }

    @Test fun remaining() {
        assertEquals(3000L, remainingMs(0.25f, 1000))
        assertNull(remainingMs(0.001f, 1000))
        assertNull(remainingMs(null, 1000))
    }
}
