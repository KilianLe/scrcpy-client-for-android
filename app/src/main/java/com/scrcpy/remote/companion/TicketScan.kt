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
import android.util.Log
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
    private const val PAGE_WIDTH = 1_800
    private const val MAX_PICTURE_SIDE = 3_000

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
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val context = coroutineContext
        return CodeSearch.find(pixels, bitmap.width, bitmap.height) { context.ensureActive() }
            .map { (content, code) -> FoundCode(content, code, text) }
    }
}
