package com.evcalex.testcard.tv

import com.evcalex.testcard.tv.ui.components.GentleSpec
import com.evcalex.testcard.tv.ui.components.PivotRowSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class MotionTest {
    @Test fun aRowSlidesSoTheFocusStaysAtItsLead() {
        val spec = PivotRowSpec(40f)
        // A card further along is brought back to the lead, whether on screen or past the edge.
        assertEquals(260f, spec.calculateScrollDistance(300f, 200f, 1800f))
        assertEquals(1960f, spec.calculateScrollDistance(2000f, 200f, 1800f))
        // A card left of the lead pulls the row back.
        assertEquals(-40f, spec.calculateScrollDistance(0f, 200f, 1800f))
    }

    @Test fun aListMovesOnlyAsFarAsItMust() {
        assertEquals(0f, GentleSpec.calculateScrollDistance(100f, 300f, 1000f))
        assertEquals(-50f, GentleSpec.calculateScrollDistance(-50f, 300f, 1000f))
        assertEquals(100f, GentleSpec.calculateScrollDistance(800f, 300f, 1000f))
    }
}
