package com.aura.tv

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent

/** Manual focus moves do not get ViewRoot's normal navigation sound. Respect system sound settings. */
internal object AuraNavigationSound {
    fun play(context: Context, key: Int) {
        val effect = when (key) {
            KeyEvent.KEYCODE_DPAD_UP -> AudioManager.FX_FOCUS_NAVIGATION_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> AudioManager.FX_FOCUS_NAVIGATION_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> AudioManager.FX_FOCUS_NAVIGATION_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> AudioManager.FX_FOCUS_NAVIGATION_RIGHT
            else -> return
        }
        (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.playSoundEffect(effect)
    }
}
