package io.nekohasekai.sagernet.widget

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import io.nekohasekai.sagernet.ktx.animationsEnabled

/** Two gentle bobs on entry, then rest even if the empty screen stays open. */
class EmptyStateIcon(context: Context, attrs: AttributeSet) : AppCompatImageView(context, attrs) {
    private val motion = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 650L
        repeatMode = ValueAnimator.REVERSE
        repeatCount = 3
        addUpdateListener {
            val amount = it.animatedValue as Float
            translationY = -4f * resources.displayMetrics.density * amount
            rotation = 6f * amount
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        motion.cancel()
        translationY = 0f
        rotation = 0f
        if (isVisible && animationsEnabled()) motion.start()
    }
}
