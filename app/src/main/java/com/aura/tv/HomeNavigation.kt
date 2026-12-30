package com.aura.tv

import android.view.KeyEvent

/** One deterministic focus graph for the fixed home grid. No wrap between rows. */
internal object HomeNavigation {
    const val COLUMNS = 5
    const val NEUTRAL = -1

    fun target(index: Int, count: Int, key: Int): Int {
        if (index !in 0 until count) return NEUTRAL
        val rowStart = index / COLUMNS * COLUMNS
        val rowEnd = minOf(rowStart + COLUMNS - 1, count - 1)
        return when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (index == rowStart) rowEnd else index - 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (index == rowEnd) rowStart else index + 1
            KeyEvent.KEYCODE_DPAD_UP -> if (index < COLUMNS) NEUTRAL else index - COLUMNS
            KeyEvent.KEYCODE_DPAD_DOWN -> if (index + COLUMNS < count) index + COLUMNS else index
            else -> index
        }
    }
}
