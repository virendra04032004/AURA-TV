package com.aura.tv

import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout

/** Reveal only when ready AND the brand has been visible for at least 500 ms. */
object AuraStartup {
    private const val MIN_VISIBLE_MS = 500L
    private class State {
        var visibleSince = -1L
        var ready = false
        var scheduled = false
        var onDone: (() -> Unit)? = null
    }

    fun show(host: FrameLayout, drawable: Int): View = View(host.context).apply {
        setBackgroundResource(drawable)
        elevation = 32f * resources.displayMetrics.density
        isClickable = true
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val state = State()
        tag = state
        host.addView(this, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val cover = this
        viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (cover.viewTreeObserver.isAlive) cover.viewTreeObserver.removeOnPreDrawListener(this)
                // Start the minimum timer after the first frame has been presented.
                cover.postOnAnimation {
                    state.visibleSince = SystemClock.uptimeMillis()
                    maybeReveal(cover, state)
                }
                return true
            }
        })
    }

    fun reveal(cover: View, onDone: () -> Unit) {
        val state = cover.tag as? State ?: return
        state.ready = true
        state.onDone = onDone
        maybeReveal(cover, state)
    }

    private fun maybeReveal(cover: View, state: State) {
        if (!state.ready || state.visibleSince < 0 || state.scheduled) return
        state.scheduled = true
        val remaining = (MIN_VISIBLE_MS - (SystemClock.uptimeMillis() - state.visibleSince)).coerceAtLeast(0L)
        cover.postDelayed({
            if (cover.isAttachedToWindow) {
                cover.animate().alpha(0f).setDuration(260L).withEndAction {
                    (cover.parent as? ViewGroup)?.removeView(cover)
                    state.onDone?.invoke()
                }.start()
            } else {
                state.onDone?.invoke()
            }
        }, remaining)
    }

    fun isNavigationKey(key: Int): Boolean = key in setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER
    )
}
