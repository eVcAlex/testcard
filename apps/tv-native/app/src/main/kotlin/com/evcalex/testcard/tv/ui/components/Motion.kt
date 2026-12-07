package com.evcalex.testcard.tv.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.BringIntoViewSpec
import kotlin.math.abs

/**
 * How things move under the remote. Focus changes ease rather than snap, and a row glides under a focus that stays put, the way the
 * big streaming apps feel: the eye follows one place on the screen instead of chasing the highlight to the edge.
 */
object Motion {
    /** How much a focused poster grows. Rows leave room around their cards for it. */
    const val POSTER_LIFT = 1.1f
    /** How much a focused button grows. */
    const val BUTTON_LIFT = 1.06f

    /** Focus growing and settling: quick, with the slightest give and no wobble. */
    fun <T> lift(): AnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = 600f)

    /** A row or list scrolling to the focus: smooth enough to follow, quick enough that holding a direction never lags behind. */
    fun <T> glide(): AnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)

    /** Colours fading between rest and focus. */
    const val FADE_MS = 140
}

/**
 * Keeps the focused card's leading edge [leadPx] from the row's start, so moving along a row slides the row, not the focus. The
 * row's own ends still stop it: the first cards are focused in place and the last ones walk the focus to the far end.
 */
class PivotRowSpec(private val leadPx: Float) : BringIntoViewSpec {
    @Deprecated("Kept for the scroll's animation in this Compose version")
    override val scrollAnimationSpec: AnimationSpec<Float> = Motion.glide()

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - leadPx
}

/**
 * Never scrolls to the focus: for a page that moves itself a whole section at a time in code (a title's page: its header, its
 * episodes, More like this), so the focus scroll does not stop it halfway.
 */
object StillSpec : BringIntoViewSpec {
    @Deprecated("Kept for the scroll's animation in this Compose version")
    override val scrollAnimationSpec: AnimationSpec<Float> = Motion.glide()

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Scrolls only as far as needed to show what has focus, with the app's own glide. Used by lists that line themselves up in code
 * (the landing page's rows), so the platform's own TV pivot never pulls against them.
 */
object GentleSpec : BringIntoViewSpec {
    @Deprecated("Kept for the scroll's animation in this Compose version")
    override val scrollAnimationSpec: AnimationSpec<Float> = Motion.glide()

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        return when {
            offset >= 0 && trailing <= containerSize -> 0f
            offset < 0 && trailing > containerSize -> 0f
            abs(offset) < abs(trailing - containerSize) -> offset
            else -> trailing - containerSize
        }
    }
}
