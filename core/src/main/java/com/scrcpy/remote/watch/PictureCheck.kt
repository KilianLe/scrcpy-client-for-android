package com.scrcpy.remote.watch

import kotlin.math.abs

/** Tells a picture from the empty place an app leaves until it has loaded it. */
object PictureCheck {
    /** Points looked at on each side. */
    const val POINTS = 16

    /** How far apart two shades may be and still be the same colour. */
    private const val SAME_SHADE = 8

    /** In hundredths. A page of text is mostly white too, but not that much. */
    private const val MIN_OTHERS = 2

    /** [colors]: some points of the picture, as Android numbers them. */
    fun isEmpty(colors: IntArray): Boolean {
        if (colors.isEmpty()) return true
        val main = colors.toList().groupingBy { it }.eachCount().maxBy { it.value }.key
        return colors.count { !isSame(it, main) } * 100 < colors.size * MIN_OTHERS
    }

    private fun isSame(one: Int, other: Int): Boolean =
        listOf(0, 8, 16).all { shift -> abs((one shr shift and 0xFF) - (other shr shift and 0xFF)) <= SAME_SHADE }
}
