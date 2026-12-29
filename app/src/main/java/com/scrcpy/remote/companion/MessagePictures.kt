package com.scrcpy.remote.companion

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.core.graphics.drawable.toBitmap
import androidx.core.os.BundleCompat
import com.scrcpy.remote.watch.WatchRemoteProtocol
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max

/** The pictures that come with a message, made small enough for the watch and for Bluetooth. */
internal object MessagePictures {
    private const val MAX_SIDE = 400

    /** In Base64, or null when the app does not let it be read. */
    fun read(context: Context, uri: Uri): String? = try {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = (max(size.outWidth, size.outHeight) / MAX_SIDE).coerceAtLeast(1)
        }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }?.let(::encode)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    /** The large picture of a notification, if it has one. */
    fun of(context: Context, notification: Notification): String? {
        val extras = notification.extras
        val bitmap = BundleCompat.getParcelable(extras, Notification.EXTRA_PICTURE, Bitmap::class.java)
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BundleCompat.getParcelable(extras, Notification.EXTRA_PICTURE_ICON, Icon::class.java)
                    ?.loadDrawable(context)?.toBitmap()
            } else {
                null
            }
        return bitmap?.let(::encode)
    }

    private fun encode(picture: Bitmap): String? {
        val side = max(picture.width, picture.height)
        if (side == 0) return null
        val scale = minOf(1f, MAX_SIDE.toFloat() / side)
        val width = (picture.width * scale).toInt().coerceAtLeast(1)
        val height = (picture.height * scale).toInt().coerceAtLeast(1)
        // One kept by the graphics chip cannot be scaled as it is.
        val readable = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        val small = Bitmap.createScaledBitmap(readable ?: return null, width, height, true)
        return listOf(75, 55, 35).firstNotNullOfOrNull { quality ->
            val jpeg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            Base64.encodeToString(jpeg, Base64.NO_WRAP).takeIf { it.length <= WatchRemoteProtocol.MAX_ICON_LENGTH }
        }
    }
}
