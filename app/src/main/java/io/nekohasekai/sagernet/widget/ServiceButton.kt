package io.nekohasekai.sagernet.widget

import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.view.PointerIcon
import android.view.View
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.TooltipCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import androidx.vectordrawable.graphics.drawable.Animatable2Compat
import androidx.vectordrawable.graphics.drawable.AnimatedVectorDrawableCompat
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.BaseProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.*

class ServiceButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) :
    FloatingActionButton(context, attrs, defStyleAttr) {

    private val callback = object : Animatable2Compat.AnimationCallback() {
        override fun onAnimationEnd(drawable: Drawable) {
            super.onAnimationEnd(drawable)
            var next = animationQueue.peek() ?: return
            if (next.icon.current == drawable) {
                animationQueue.pop()
                next = animationQueue.peek() ?: return
            }
            next.start()
        }
    }

    private inner class AnimatedState(
        @DrawableRes resId: Int,
        private val onStart: BaseProgressIndicator<*>.() -> Unit = { hideProgress() }
    ) {
        val icon: AnimatedVectorDrawableCompat =
            AnimatedVectorDrawableCompat.create(context, resId)!!.apply {
                registerAnimationCallback(this@ServiceButton.callback)
            }

        fun start() {
            setImageDrawable(icon)
            icon.start()
            progress.onStart()
        }

        fun stop() = icon.stop()
    }

    private fun lifecycleOwner(): LifecycleOwner =
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>()
            .first()

    private val iconStopped by lazy { AnimatedState(R.drawable.ic_service_stopped) }
    private val iconConnecting by lazy {
        AnimatedState(R.drawable.ic_service_connecting) {
            hideProgress()
            val owner = lifecycleOwner()
            delayedAnimation = owner.lifecycleScope.launch {
                delay(context.resources.getInteger(android.R.integer.config_mediumAnimTime) + 1000L)
                owner.withStarted {
                    if (lastServiceState == BaseService.State.Connecting && !useCoreIcon) {
                        isIndeterminate = true
                        show()
                    }
                }
            }
        }
    }
    private val iconConnected by lazy { AnimatedState(R.drawable.ic_service_connected) }
    private val iconStopping by lazy { AnimatedState(R.drawable.ic_service_stopping) }
    private val animationQueue = ArrayDeque<AnimatedState>()

    var useCoreIcon = false
        set(value) {
            if (field == value) return
            field = value
            changeState(lastServiceState, lastServiceState, animate = false)
        }

    private var checked = false
    private var homeActionMode = false
    private var lastServiceState = BaseService.State.Idle
    private var delayedAnimation: Job? = null
    private lateinit var progress: BaseProgressIndicator<*>
    fun initProgress(progress: BaseProgressIndicator<*>) {
        this.progress = progress
    }

    /** Switches between Home VPN connect/disconnect mode and secondary-tab Home return icon. */
    fun setHomeActionMode(enabled: Boolean) {
        if (homeActionMode == enabled) return
        homeActionMode = enabled
        if (enabled) {
            animationQueue.peekFirst()?.stop()
            animationQueue.clear()
            hideProgress()
            checked = false
            refreshDrawableState()
            setImageResource(R.drawable.ic_baseline_home_24)
            val homeDesc = context.getText(R.string.menu_home)
            contentDescription = homeDesc
            TooltipCompat.setTooltipText(this, homeDesc)
        } else {
            changeState(lastServiceState, lastServiceState, animate = false)
        }
    }

    fun hideProgress() {
        delayedAnimation?.cancel()
        delayedAnimation = null
        progress.hide()
        progress.visibility = View.INVISIBLE
    }

    override fun onCreateDrawableState(extraSpace: Int): IntArray {
        val drawableState = super.onCreateDrawableState(extraSpace + 1)
        if (checked) View.mergeDrawableStates(
            drawableState,
            intArrayOf(android.R.attr.state_checked)
        )
        return drawableState
    }

    fun changeState(state: BaseService.State, previousState: BaseService.State, animate: Boolean) {
        lastServiceState = state
        // A queued icon animation can finish after the service has already connected.
        if (state != BaseService.State.Connecting) hideProgress()
        if (homeActionMode) {
            hideProgress()
            checked = false
            refreshDrawableState()
            setImageResource(R.drawable.ic_baseline_home_24)
            val homeDesc = context.getText(R.string.menu_home)
            contentDescription = homeDesc
            TooltipCompat.setTooltipText(this, homeDesc)
            isEnabled = true
            if (Build.VERSION.SDK_INT >= 24) pointerIcon = PointerIcon.getSystemIcon(
                context,
                PointerIcon.TYPE_HAND
            )
            return
        }
        if (useCoreIcon) {
            // Keep the service state and accessibility actions, without queuing vector morphs.
            val running = animationQueue.peekFirst()
            animationQueue.clear()
            running?.stop()
            hideProgress()
            setImageResource(if (state == BaseService.State.Connected)
                R.drawable.ic_dock_power_on else R.drawable.ic_dock_power_off)
            if (state == BaseService.State.Connecting || state == BaseService.State.Stopping) {
                progress.isIndeterminate = true
                progress.show()
            }
        } else when (state) {
            BaseService.State.Connecting -> changeState(iconConnecting, animate)
            BaseService.State.Connected -> changeState(iconConnected, animate)
            BaseService.State.Stopping -> {
                changeState(iconStopping, animate && previousState == BaseService.State.Connected)
            }
            else -> changeState(iconStopped, animate)
        }
        checked = state == BaseService.State.Connected
        refreshDrawableState()
        val description = context.getText(if (state.canStop) R.string.disconnect else R.string.connect)
        contentDescription = description
        TooltipCompat.setTooltipText(this, description)
        isEnabled = true
        if (Build.VERSION.SDK_INT >= 24) pointerIcon = PointerIcon.getSystemIcon(
            context,
            PointerIcon.TYPE_HAND
        )
    }

    private fun changeState(icon: AnimatedState, animate: Boolean) {
        fun counters(a: AnimatedState, b: AnimatedState): Boolean =
            a == iconStopped && b == iconConnecting ||
                    a == iconConnecting && b == iconStopped ||
                    a == iconConnected && b == iconStopping ||
                    a == iconStopping && b == iconConnected
        if (animate) {
            if (animationQueue.size < 2 || !counters(animationQueue.last, icon)) {
                animationQueue.add(icon)
                if (animationQueue.size == 1) icon.start()
            } else animationQueue.removeLast()
        } else {
            animationQueue.peekFirst()?.stop()
            animationQueue.clear()
            icon.start()    // force ensureAnimatorSet to be called so that stop() will work
            icon.stop()
        }
    }
}
