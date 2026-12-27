package com.scrcpy.remote.companion

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.Base64
import androidx.core.graphics.drawable.toBitmap
import com.scrcpy.remote.watch.StoredShortcut
import com.scrcpy.remote.watch.WatchRemoteProtocol
import java.io.ByteArrayOutputStream

/** The installed app's own icon, sized for a button on the watch. */
internal object ShortcutIcons {
    /** 48 dp on the 320 dpi screen of a Pixel Watch. */
    private const val SIZE_PX = 96

    fun base64Png(context: Context, shortcut: StoredShortcut): String? {
        val packageName = shortcut.packageName ?: RemoteIntents.browserPackage(context) ?: return null
        val icon = try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val png = ByteArrayOutputStream().use { output ->
            icon.toBitmap(SIZE_PX, SIZE_PX).compress(Bitmap.CompressFormat.PNG, 100, output)
            output.toByteArray()
        }
        return Base64.encodeToString(png, Base64.NO_WRAP).takeIf { it.length <= WatchRemoteProtocol.MAX_ICON_LENGTH }
    }
}
