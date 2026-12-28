package com.scrcpy.remote.companion

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.WriterException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.encoder.SymbolShapeHint
import com.scrcpy.remote.watch.TicketCode

/** Finds the codes of a page or a picture wherever they are in it, and draws them again square by square. */
internal object CodeSearch {
    private const val MAX_CODES = 6
    private const val SEARCH_NS = 12_000_000_000L
    private const val WHITE = -1
    private const val BLACK = 0xFF shl 24

    /**
     * Two of these codes are only found around the middle of a picture, so it is looked at through
     * windows of these widths, a third of a window apart.
     */
    private val windows = listOf(1f, 0.7f, 0.5f, 0.35f, 0.25f)

    private val formats = listOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX)

    /** Codes that begin with a mark that is not part of their text, and would be lost. */
    private val markedKinds = setOf("]Q3", "]Q4", "]Q5", "]Q6", "]d2", "]d3", "]d5", "]d6")

    /**
     * What the codes say, one character per byte, and their squares. [pixels] is changed: a code
     * that was found is painted over. [onStep] may throw to stop the search.
     */
    fun find(pixels: IntArray, width: Int, height: Int, onStep: () -> Unit = {}): List<Pair<String, TicketCode>> {
        val picture = Picture(pixels, width, height)
        val found = mutableListOf<Pair<String, TicketCode>>()
        val end = System.nanoTime() + SEARCH_NS
        for (window in listOf<Float?>(null) + windows) {
            for (area in if (window == null) listOf(picture.whole) else picture.areas(window)) {
                while (found.size < MAX_CODES) {
                    onStep()
                    if (System.nanoTime() - end > 0) return found
                    val result = decode(picture.source(area), thorough = window == null) ?: break
                    val code = redraw(result)
                    if (code != null && found.none { it.first == result.text }) found += result.text to code
                    // The next look must find another one.
                    if (!picture.hide(area, result)) break
                }
            }
        }
        return found
    }

    private class Area(val left: Int, val top: Int, val width: Int, val height: Int)

    private class Picture(private val pixels: IntArray, private val width: Int, private val height: Int) {
        private var source = RGBLuminanceSource(width, height, pixels)
        val whole = Area(0, 0, width, height)

        fun areas(window: Float): List<Area> {
            val side = (minOf(width, height) * window).toInt().coerceAtLeast(1)
            fun places(length: Int) = (0..length - side step (side / 3).coerceAtLeast(1)).toList() + (length - side)
            return places(height).distinct().flatMap { top -> places(width).distinct().map { Area(it, top, side, side) } }
        }

        fun source(area: Area): LuminanceSource = source.crop(area.left, area.top, area.width, area.height)

        fun hide(area: Area, result: Result): Boolean {
            val points = result.resultPoints.orEmpty().filterNotNull()
            if (points.isEmpty()) return false
            val left = points.minOf { it.x }
            val right = points.maxOf { it.x }
            val top = points.minOf { it.y }
            val bottom = points.maxOf { it.y }
            // The corners of a QR code are only known by the middle of its three large squares.
            val margin = maxOf(right - left, bottom - top) / 4
            fun reach(start: Int, from: Float, to: Float, length: Int) =
                (start + (from - margin).toInt()).coerceAtLeast(0)..(start + (to + margin).toInt()).coerceAtMost(length - 1)
            for (y in reach(area.top, top, bottom, height)) {
                for (x in reach(area.left, left, right, width)) pixels[y * width + x] = WHITE
            }
            source = RGBLuminanceSource(width, height, pixels)
            return true
        }
    }

    private fun decode(source: LuminanceSource, thorough: Boolean): Result? {
        val hints = mutableMapOf<DecodeHintType, Any>(
            DecodeHintType.POSSIBLE_FORMATS to if (thorough) formats else formats - BarcodeFormat.QR_CODE,
            // One character per byte, whatever the bytes stand for.
            DecodeHintType.CHARACTER_SET to "ISO-8859-1",
        )
        if (thorough) hints[DecodeHintType.TRY_HARDER] = true
        return try {
            MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)), hints)
        } catch (_: ReaderException) {
            null
        } catch (_: IndexOutOfBoundsException) {
            // From the library, for shapes that only look like a code.
            null
        }
    }

    /** The squares of the same code, checked by reading them again; null when they do not say the same. */
    private fun redraw(result: Result): TicketCode? {
        val hints = mutableMapOf<EncodeHintType, Any>(EncodeHintType.MARGIN to 0)
        // Fewer squares, which a watch shows larger.
        if (result.barcodeFormat == BarcodeFormat.AZTEC) hints[EncodeHintType.ERROR_CORRECTION] = 23
        if (result.barcodeFormat == BarcodeFormat.DATA_MATRIX) {
            hints[EncodeHintType.DATA_MATRIX_SHAPE] = SymbolShapeHint.FORCE_SQUARE
        }
        if (result.text.any { it.code > 0xFF }) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        val squares = try {
            MultiFormatWriter().encode(result.text, result.barcodeFormat, 0, 0, hints)
        } catch (_: WriterException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (squares.width != squares.height) return null
        val code = TicketCode.of(squares.width) { x, y -> squares.get(x, y) } ?: return null
        val again = decode(sourceOf(code), thorough = true) ?: return null
        val same = again.text == result.text && again.barcodeFormat == result.barcodeFormat
        val kind = result.resultMetadata?.get(ResultMetadataType.SYMBOLOGY_IDENTIFIER)
        val marked = kind in markedKinds && again.resultMetadata?.get(ResultMetadataType.SYMBOLOGY_IDENTIFIER) != kind
        return if (same && !marked) code else null
    }

    private fun sourceOf(code: TicketCode): LuminanceSource {
        val side = (code.size + 2 * CHECK_MARGIN) * CHECK_SCALE
        val pixels = IntArray(side * side) { index ->
            val x = index % side / CHECK_SCALE - CHECK_MARGIN
            val y = index / side / CHECK_SCALE - CHECK_MARGIN
            if (x in 0 until code.size && y in 0 until code.size && code.isDark(x, y)) BLACK else WHITE
        }
        return RGBLuminanceSource(side, side, pixels)
    }

    private const val CHECK_SCALE = 4
    private const val CHECK_MARGIN = 4
}
