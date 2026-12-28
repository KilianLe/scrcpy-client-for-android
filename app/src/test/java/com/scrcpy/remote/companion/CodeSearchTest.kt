package com.scrcpy.remote.companion

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Every code here is made up, and drawn as a ticket has it: small, and anywhere on the page. */
class CodeSearchTest {
    private val eTicket = ("i0CVTESTPN1234567891911" + "01/02/1970FRPLYFRLPD0660704/01").padEnd(115, 'X') + "0".repeat(16)

    /** Signed bytes, which are no text at all. */
    private val signed = Random(7).let { random -> String(CharArray(300) { random.nextInt(256).toChar() }) }

    private class Page(val width: Int, val height: Int) {
        val pixels = IntArray(width * height) { -1 }

        fun dark(x: Int, y: Int) {
            pixels[y * width + x] = 0xFF shl 24
        }

        /** Rows of small marks, as lines of text are for the search. */
        fun write(rows: IntRange) {
            val random = Random(1)
            for (row in rows step 40) {
                for (x in 100 until width - 100) if (x / 8 % 6 != 0 && random.nextInt(3) == 0) for (y in 0 until 18) dark(x, row + y)
            }
        }

        fun draw(format: BarcodeFormat, text: String, left: Int, top: Int, square: Int): Page {
            val code = MultiFormatWriter().encode(text, format, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
            for (y in 0 until code.height * square) {
                for (x in 0 until code.width * square) {
                    if (code.get(x / square, y / square)) dark(left + x, top + y)
                }
            }
            return this
        }

        fun search() = CodeSearch.find(pixels, width, height)
    }

    @Test fun theCodeOfAPrintedTicketIsFoundInACorner() {
        val page = Page(1_800, 2_546)
        page.write(1_000..2_300)
        val found = page.draw(BarcodeFormat.AZTEC, eTicket, 1_250, 220, 6).search()
        assertEquals(listOf(eTicket), found.map { it.first })
    }

    @Test fun theCodeOfAScreenshotIsFound() {
        for (format in listOf(BarcodeFormat.AZTEC, BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX)) {
            val page = Page(1_080, 2_400)
            page.write(1_500..2_200)
            val found = page.draw(format, eTicket, 300, 700, 9).search()
            assertEquals("$format", listOf(eTicket), found.map { it.first })
        }
    }

    @Test fun signedBytesAreKeptAsTheyAre() {
        for (format in listOf(BarcodeFormat.AZTEC, BarcodeFormat.QR_CODE)) {
            val found = Page(1_080, 1_400).draw(format, signed, 200, 300, 6).search()
            assertEquals("$format", listOf(signed), found.map { it.first })
        }
    }

    @Test fun severalTravellersHaveSeveralCodes() {
        val other = eTicket.replace("TESTPN", "OTHER1")
        val found = Page(1_800, 2_546)
            .draw(BarcodeFormat.AZTEC, eTicket, 200, 300, 6)
            .draw(BarcodeFormat.AZTEC, other, 200, 1_500, 6)
            .search()
        assertEquals(setOf(eTicket, other), found.map { it.first }.toSet())
    }

    @Test fun aPageWithoutACodeHasNone() {
        val page = Page(900, 1_200)
        page.write(100..1_000)
        assertTrue(page.search().isEmpty())
    }
}
