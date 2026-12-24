package com.garrietta.crescent.design

import android.animation.ValueAnimator
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator

/**
 * Three curves, named for what the moon does. Nothing on the keyboard waits for an animation:
 * a key shows as pressed in the frame it is touched, and only its release is eased.
 */
object Motion {
    /** Things arriving: fast out of the gate, long settle. */
    val rise: Interpolator = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    /** Things leaving. */
    val set: Interpolator = PathInterpolator(0.4f, 0f, 1f, 1f)

    const val RELEASE_MS = 140L
    const val ARC_MS = 180L
    const val TRAVEL_MS = 260L
    const val PANEL_MS = 180L

    /** False when the phone is set to remove animations. */
    val on: Boolean get() = ValueAnimator.areAnimatorsEnabled()
}

/** Spacing and touch sizes, dp. Everything sits on a 4 dp grid. */
object Space {
    const val LINE = 46f
    const val LINE_TOP = 5f
    const val LINE_GAP = 6f
    const val TOUCH = 48f
    const val PAGE = 22f
    /** Room between two stones, all of it. */
    const val KEY_GAP = 5f
    const val ROW_GAP = 6f
}
