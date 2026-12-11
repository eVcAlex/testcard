package com.evcalex.testcard.core

import com.evcalex.testcard.core.playback.ZAP_SETTLE_MS
import com.evcalex.testcard.core.playback.ZapPace
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

class ZapPaceTest {
    @Test
    fun `one press connects at once`() {
        val pace = ZapPace()
        pace.pressed(10_000)
        assertEquals(0L, pace.waitMs())
    }

    @Test
    fun `quick presses wait, a slow one does not`() {
        val pace = ZapPace()
        pace.pressed(10_000)
        pace.pressed(10_150)
        assertEquals(ZAP_SETTLE_MS, pace.waitMs())
        pace.pressed(10_300)
        assertEquals(ZAP_SETTLE_MS, pace.waitMs())
        pace.pressed(12_000)
        assertEquals(0L, pace.waitMs())
    }
}
