package io.nekohasekai.sagernet.widget

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import com.google.android.material.materialswitch.MaterialSwitch
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.HapticHelper

/** Material animates the thumb and tints its icon from the active theme. */
class V4Switch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : MaterialSwitch(context, attrs) {
    init {
        setThumbIconResource(R.drawable.v4_switch_icon)
    }

    // A drag commits inside onTouchEvent. A tap can call performClick later,
    // including through accessibility. Rebinding isChecked must stay silent.
    private var releasing = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val before = isChecked
        releasing = event.actionMasked == MotionEvent.ACTION_UP
        return try {
            super.onTouchEvent(event)
        } finally {
            if (releasing && before != isChecked) HapticHelper.switchChanged(this, isChecked)
            releasing = false
        }
    }

    override fun performClick(): Boolean {
        val before = isChecked
        val handled = super.performClick()
        if (!releasing && before != isChecked) HapticHelper.switchChanged(this, isChecked)
        return handled
    }
}
