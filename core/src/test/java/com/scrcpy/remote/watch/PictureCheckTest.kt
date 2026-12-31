package com.scrcpy.remote.watch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureCheckTest {
    private val size = PictureCheck.POINTS * PictureCheck.POINTS
    private val grey = 0xFF303030.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test fun aPlaceOfOneColourIsNotAPictureYet() {
        assertTrue(PictureCheck.isEmpty(IntArray(0)))
        assertTrue(PictureCheck.isEmpty(IntArray(size) { grey }))
        assertTrue(PictureCheck.isEmpty(IntArray(size) { grey + it % 4 }))
        // Something turns in the middle of it.
        assertTrue(PictureCheck.isEmpty(IntArray(size) { if (it in 100..103) white else grey }))
    }

    @Test fun aPhotoOrAPageOfTextIsAPicture() {
        assertFalse(PictureCheck.isEmpty(IntArray(size) { 0xFF000000.toInt() or (it * 0x010101 and 0xFFFFFF) }))
        assertFalse(PictureCheck.isEmpty(IntArray(size) { if (it % 12 == 0) grey else white }))
    }
}
