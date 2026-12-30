package io.nekohasekai.sagernet.ui

import android.view.View
import android.view.animation.AnimationUtils
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.animationsEnabled
import io.nekohasekai.sagernet.utils.HapticHelper

internal fun View.screenEnter(forward: Boolean): Int {
    if (!animationsEnabled()) return 0
    val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
    return if (forward != rtl) R.animator.dock_content_enter else R.animator.dock_content_return
}

// Only animate user-selected content, never background data refreshes or restored selections.
internal fun View.switchSection(source: View, previous: Int, next: Int) {
    if (previous == next || !source.isShown) return
    HapticHelper.perform(source.context, source, HapticHelper.HapticKind.SELECTION)
    revealSection(next > previous)
}

internal fun View.revealSection(forward: Boolean) {
    animate().cancel()
    if (!animationsEnabled()) {
        translationX = 0f
        alpha = 1f
        return
    }
    val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
    translationX = resources.displayMetrics.density * if (forward != rtl) 12f else -12f
    alpha = .65f
    val easing = com.google.android.material.R.interpolator.m3_sys_motion_easing_standard_decelerate
    animate().translationX(0f).alpha(1f).setDuration(190L)
        .setInterpolator(AnimationUtils.loadInterpolator(context, easing))
        .start()
}
