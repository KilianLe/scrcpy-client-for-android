package com.scrcpy.remote.wear

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest

/** A fixed microphone on the watch face that opens the voice remote. */
class RemoteComplicationService : ComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? = dataFor(type)

    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        listener.onComplicationData(dataFor(request.complicationType))
    }

    private fun dataFor(type: ComplicationType): ComplicationData? {
        val image = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_remote_mic)).build()
        val description = PlainComplicationText.Builder(getString(R.string.remote_title)).build()
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, WearMainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return when (type) {
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData.Builder(image, description).setTapAction(open).build()
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(
                    PlainComplicationText.Builder(getString(R.string.remote_dictate)).build(),
                    description,
                ).setMonochromaticImage(image).setTapAction(open).build()
            else -> null
        }
    }
}
