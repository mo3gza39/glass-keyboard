package com.glass.keyboard

/* Hiding the keyboard: the button that comes after a while without typing, and the one-time lesson on swiping the toolbar down. */

/** How long without typing before the hide button comes. */
internal const val IDLE_HIDE_MS = 15_000L
/** It goes this long after you touch the keyboard again. */
internal const val HIDE_LINGER_MS = 2_000L
/** The first times it comes, it glows. */
internal const val HIDE_GLOW_TIMES = 3

/** Starts counting again: the hide button comes when nothing is typed or touched for [IDLE_HIDE_MS]. */
internal fun GlassIME.armIdleHide() {
    if (root == null) return
    bar.removeCallbacks(idleShow)
    if (prefs.getBoolean(Prefs.HIDE_BUTTON, true)) bar.postDelayed(idleShow, IDLE_HIDE_MS)
}

/** The hide button slides in (glowing, the first few times). */
internal fun GlassIME.showHideButton() {
    if (root == null || !isInputViewShown) return
    slideHideIn()
}

internal fun GlassIME.slideHideIn() {
    val n = prefs.getInt(Prefs.HIDE_GLOW_N, 0)
    bar.hideGlow = n < HIDE_GLOW_TIMES
    if (n < HIDE_GLOW_TIMES) prefs.edit().putInt(Prefs.HIDE_GLOW_N, n + 1).apply()
    bar.hideShown = true
}

/** Any touch on the keyboard: a hide button that is showing goes a moment later, and the count starts again. */
internal fun GlassIME.keyboardTouched() {
    if (root == null) return
    if (bar.hideShown) {
        bar.removeCallbacks(idleHide)
        bar.postDelayed(idleHide, HIDE_LINGER_MS)
    }
    if (bar.swipeTeach) endSwipeTeach()
    armIdleHide()
}

/** The keyboard went away: everything is reset, without animation. */
internal fun GlassIME.stopIdleHide() {
    if (root == null) return
    bar.removeCallbacks(idleShow); bar.removeCallbacks(idleHide)
    bar.hideShown = false; bar.hideGlow = false
}

/** Once, the first time the keyboard opens with this version: the toolbar shows it can be swiped down. */
internal fun GlassIME.maybeSwipeTeach() {
    if (root == null || prefs.getBoolean(Prefs.SWIPE_TAUGHT, false) || mode != Mode.KEYS) return
    prefs.edit().putBoolean(Prefs.SWIPE_TAUGHT, true).apply()
    bar.swipeTeach = true
    bar.tip = getString(R.string.swipe_hide_tip)
    bar.postDelayed({ endSwipeTeach() }, 6000)
}

internal fun GlassIME.endSwipeTeach() {
    if (!bar.swipeTeach) return
    bar.swipeTeach = false
    if (bar.tip == getString(R.string.swipe_hide_tip)) bar.tip = null
}
