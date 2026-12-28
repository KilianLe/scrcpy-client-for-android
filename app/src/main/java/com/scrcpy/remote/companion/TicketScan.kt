package com.scrcpy.remote.companion

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.WriterException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.encoder.SymbolShapeHint
import com.scrcpy.remote.watch.TicketCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** A code found in a file. [content] holds one character per byte, [text] is what is written around it. */
internal class FoundCode(val content: String, val code: TicketCode, val text: String)

/** Finds the codes of the tickets in a picture or a PDF, on this phone and without the network. */
internal object TicketScan {
    private const val TAG = "TicketScan"
    private const val MAX_FILE_BYTES = 25L * 1024 * 1024
    private const val MAX_PAGES = 10
    private const val MAX_CODES = 6
    private const val PAGE_WIDTH = 1_800
    private const val MAX_PICTURE_SIDE = 3_000
    private const val SEARCH_MS = 12_000L

    /**
     * Two of these codes are only found around the middle of a picture, so it is looked at through
     * windows of these widths, a third of a window apart.
     */
    private val windows = listOf(1f, 0.7f, 0.5f, 0.35f, 0.25f)

    private val formats = listOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX)

    /** Codes that begin with a mark that is not part of their text, and would be lost. */
    private val markedKinds = setOf("]Q3", "]Q4", "]Q5", "]Q6", "]d2", "]d3", "]d5", "]d6")

    /** Null when the file cannot be read; empty when it has no code. */
    suspend fun read(context: Context, uri: Uri): List<FoundCode>? = withContext(Dispatchers.IO) {
        val copy = File.createTempFile("ticket", null, context.cacheDir)
        try {
            when {
                !copyTo(context, uri, copy) -> null
                isPdf(copy) -> readPdf(copy)
                else -> readPicture(copy)
            }
        } catch (e: IOException) {
            Log.w(TAG, "The file cannot be read", e)
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "The file is protected", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "The file is too large", e)
            null
        } finally {
            copy.delete()
        }
    }

    /** Another app names the file, so only what it serves itself is opened, and only up to a size. */
    private fun copyTo(context: Context, uri: Uri, copy: File): Boolean {
        val own = uri.authority.orEmpty().let { it == context.packageName || it.startsWith("${context.packageName}.") }
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || own) return false
        val input = context.contentResolver.openInputStream(uri) ?: return false
        var total = 0L
        input.use { source ->
            copy.outputStream().use { target ->
                val buffer = ByteArray(64 * 1024)
                var count = source.read(buffer)
                while (count >= 0 && total <= MAX_FILE_BYTES) {
                    target.write(buffer, 0, count)
                    total += count
                    count = source.read(buffer)
                }
            }
        }
        return total in 1..MAX_FILE_BYTES
    }

    private fun isPdf(file: File): Boolean = file.inputStream().use { input ->
        val start = ByteArray(1024)
        val count = input.read(start)
        count > 0 && "%PDF" in String(start, 0, count, Charsets.ISO_8859_1)
    }

    private suspend fun readPdf(file: File): List<FoundCode> {
        val found = mutableListOf<FoundCode>()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { pdf ->
                for (index in 0 until minOf(pdf.pageCount, MAX_PAGES)) {
                    pdf.openPage(index).use { page ->
                        val height = (PAGE_WIDTH.toLong() * page.height / page.width.coerceAtLeast(1)).toInt()
                        val bitmap = Bitmap.createBitmap(PAGE_WIDTH, height.coerceIn(1, PAGE_WIDTH * 3), Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        found += codesIn(bitmap, textOf(page))
                        bitmap.recycle()
                    }
                }
            }
        }
        return found.distinctBy { it.content }
    }

    private fun textOf(page: PdfRenderer.Page): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            page.textContents.joinToString("\n") { it.text }
        } else {
            ""
        }

    private suspend fun readPicture(file: File): List<FoundCode>? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(size.outWidth, size.outHeight) / inSampleSize > MAX_PICTURE_SIDE) inSampleSize *= 2
        }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
        return codesIn(bitmap, "").also { bitmap.recycle() }
    }

    private suspend fun codesIn(bitmap: Bitmap, text: String): List<FoundCode> {
        val picture = Picture(bitmap)
        val found = mutableListOf<FoundCode>()
        val end = SystemClock.elapsedRealtime() + SEARCH_MS
        for (window in listOf<Float?>(null) + windows) {
            for (area in if (window == null) listOf(picture.whole) else picture.areas(window)) {
                while (found.size < MAX_CODES) {
                    coroutineContext.ensureActive()
                    if (SystemClock.elapsedRealtime() > end) return found
                    val result = decode(picture.source(area), thorough = window == null) ?: break
                    val code = redraw(result)
                    if (code == null) Log.w(TAG, "A ${result.barcodeFormat} code cannot be drawn again")
                    if (code != null && found.none { it.content == result.text }) {
                        found += FoundCode(result.text, code, text)
                    }
                    // The next look must find another one.
                    if (!picture.hide(area, result)) break
                }
            }
        }
        return found
    }

    private class Area(val left: Int, val top: Int, val width: Int, val height: Int)

    private class Picture(bitmap: Bitmap) {
        private val width = bitmap.width
        private val height = bitmap.height
        private val pixels = IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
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
                for (x in reach(area.left, left, right, width)) pixels[y * width + x] = Color.WHITE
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
        } catch (e: WriterException) {
            Log.w(TAG, "The code cannot be written", e)
            return null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The code cannot be written", e)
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
            if (x in 0 until code.size && y in 0 until code.size && code.isDark(x, y)) Color.BLACK else Color.WHITE
        }
        return RGBLuminanceSource(side, side, pixels)
    }

    private const val CHECK_SCALE = 4
    private const val CHECK_MARGIN = 4
}
