package com.scrcpy.remote.wear

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.wear.compose.material.TimeTextDefaults
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import android.graphics.Canvas as BitmapCanvas

/**
 * The hours above the minutes, in thick digits that overlap, as on Pixel watch faces. Meant for a
 * black page: what separates the digits is an outline of that colour.
 */
@Composable
internal fun PixelClock(digitHeight: Dp) {
    val time = TimeTextDefaults.timeSource(TimeTextDefaults.timeFormat()).currentTime
    val digits = remember(time) { clockDigits(time).map { DIGITS[it] } }
    Canvas(Modifier.size(digitHeight * (2 - OVERLAP)).semantics { contentDescription = time }) {
        val ratio = digitHeight.toPx() / DIGIT_HEIGHT
        digits.chunked(2).forEachIndexed { row, (left, right) ->
            val step = left.width - OVERLAP * DIGIT_HEIGHT
            val start = size.width / 2 - (step + right.width) * ratio / 2
            val top = row * (1 - OVERLAP) * DIGIT_HEIGHT * ratio
            // Each one covers a little of those before it, and the tones alternate.
            drawDigit(left, Offset(start, top), ratio, if (row == 0) Sand else DarkSand)
            drawDigit(right, Offset(start + step * ratio, top), ratio, if (row == 0) DarkSand else Sand)
        }
    }
}

private fun DrawScope.drawDigit(digit: Digit, at: Offset, ratio: Float, color: Color) = withTransform({
    translate(at.x, at.y + digit.top * ratio)
    scale(ratio, ratio, Offset.Zero)
}) {
    drawPath(digit.path, Color.Black, style = Stroke(OUTLINE, join = StrokeJoin.Round))
    drawPath(digit.path, color)
}

/** Where a picture of a digit goes in the clock, from its top left corner. All in the unit asked for. */
internal class DigitPlace(val digit: Int, val dark: Boolean, val x: Float, val y: Float, val width: Float, val height: Float)

/** The width and the height of [PixelClock]. */
internal fun clockSize(digitHeight: Float): Float = digitHeight * (2 - OVERLAP)

/** [PixelClock] for a tile, which cannot draw: its [digitPicture]s, each one over those before it. */
internal fun digitPlaces(time: String, digitHeight: Float): List<DigitPlace> {
    val ratio = digitHeight / DIGIT_HEIGHT
    return clockDigits(time).chunked(2).flatMapIndexed { row, (left, right) ->
        val step = DIGITS[left].width - OVERLAP * DIGIT_HEIGHT
        val start = clockSize(digitHeight) / 2 - (step + DIGITS[right].width) * ratio / 2
        val top = row * (1 - OVERLAP) * digitHeight
        fun place(digit: Int, dark: Boolean, x: Float) = DigitPlace(
            digit,
            dark,
            x = x - PICTURE_MARGIN * ratio,
            y = top - PICTURE_MARGIN * ratio,
            width = (DIGITS[digit].width + 2 * PICTURE_MARGIN) * ratio,
            height = (DIGIT_HEIGHT + 2 * PICTURE_MARGIN) * ratio,
        )
        listOf(place(left, row == 1, start), place(right, row == 0, start + step * ratio))
    }
}

/** A PNG of [digit] with its black outline. */
internal fun digitPicture(digit: Int, dark: Boolean, heightPx: Int): ByteArray {
    val shape = DIGITS[digit]
    val ratio = heightPx / (DIGIT_HEIGHT + 2 * PICTURE_MARGIN)
    val widthPx = ((shape.width + 2 * PICTURE_MARGIN) * ratio).roundToInt()
    val picture = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = BitmapCanvas(picture)
    canvas.scale(ratio, ratio)
    canvas.translate(PICTURE_MARGIN, PICTURE_MARGIN + shape.top)
    val path = shape.path.asAndroidPath()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = OUTLINE
    paint.strokeJoin = Paint.Join.ROUND
    paint.color = Color.Black.toArgb()
    canvas.drawPath(path, paint)
    paint.style = Paint.Style.FILL
    paint.color = (if (dark) DarkSand else Sand).toArgb()
    canvas.drawPath(path, paint)
    val png = ByteArrayOutputStream()
    picture.compress(Bitmap.CompressFormat.PNG, 100, png)
    return png.toByteArray()
}

/** The four digits of [time], which has only three before ten when it is written on 12 hours. */
internal fun clockDigits(time: String): List<Int> {
    val digits = time.filter { it.isDigit() }.map { it.digitToInt() }.takeLast(4)
    return List(4 - digits.size) { 0 } + digits
}

/** [top] is what is left empty above it, for all of them to stand on the same line. */
private class Digit(val width: Float, val top: Float, data: String) {
    val path: Path by lazy { PathParser().parsePathString(data).toPath() }
}

private val Sand = Color(0xFFEBD6AE)
private val DarkSand = Color(0xFFC9A668)

/** How much of its height a digit shares with the next one. */
private const val OVERLAP = 0.1f

/** Of the zero, in the unit of the outlines below, as [OUTLINE] whose outer half shows. */
private const val DIGIT_HEIGHT = 1480f
private const val OUTLINE = 190f

/** Leaves room for the outline, and for the six, which is taller than the others. */
private const val PICTURE_MARGIN = 140f

/** Google Sans Flex at its thickest (wght 1000, wdth 112, opsz 144), under the SIL OFL 1.1. */
private val DIGITS = listOf(
    // 0
    Digit(1466f, 0f, "M732 1480Q401 1480 200 1273Q0 1066 0 740Q0 409 201 204Q402 0 732 0Q1062 0 1264 207Q1466 415 1466 740Q1466 1060 1265 1270Q1064 1480 732 1480ZM733 986Q810 986 845 938Q881 890 881 742Q881 588 843 541Q805 494 732 494Q661 494 624 544Q586 594 586 740Q586 880 622 933Q658 986 733 986Z"),
    // 1
    Digit(1070f, 24f, "M480 1432V666L246 830L0 449L662 0H1070V1432Z"),
    // 2
    Digit(1329f, 0f, "M11 1456V1072L421 786Q518 713 590 648Q661 583 661 540Q661 513 645 500Q628 487 598 487Q557 487 492 514Q426 540 322 607L0 346Q139 148 310 74Q482 0 694 0Q995 0 1149 116Q1304 233 1304 421Q1304 545 1231 645Q1158 745 1043 842L878 982H1329V1456Z"),
    // 3
    Digit(1412f, -1f, "M717 1481Q545 1481 420 1449Q294 1417 205 1357Q116 1296 0 1161L343 956Q412 994 448 1009Q484 1024 531 1034Q579 1044 653 1044Q719 1044 753 1029Q787 1014 787 984Q787 956 751 941Q715 926 627 926H406V555H653Q732 555 757 540Q782 525 782 499Q782 472 754 459Q726 446 668 446Q613 446 568 455Q524 464 486 479Q449 493 370 528L63 298Q175 173 264 114Q354 55 461 28Q569 0 736 0Q1011 0 1181 93Q1351 185 1351 355Q1351 457 1280 539Q1209 620 1072 662V661Q1230 690 1321 782Q1412 874 1412 1009Q1412 1220 1229 1350Q1047 1481 717 1481Z"),
    // 4
    Digit(1458f, 24f, "M790 1432V1018V942V357L980 590H810L592 824H987H1085H1458V1241H0V883L766 0H1290V1432Z"),
    // 5
    Digit(1380f, 24f, "M684 1456Q535 1456 420 1429Q304 1401 213 1347Q121 1294 0 1160L312 908Q398 961 446 981Q494 1002 553 1013Q611 1024 673 1024Q729 1024 763 1005Q797 986 797 949Q797 915 763 895Q730 874 676 874Q587 874 546 881Q505 888 463 908L88 745L202 0H1298V438H561L541 543Q587 528 655 516Q723 503 832 503Q1089 503 1234 616Q1380 729 1380 938Q1380 1179 1189 1318Q998 1456 684 1456Z"),
    // 6
    Digit(1406f, -39f, "M699 1519Q386 1519 193 1373Q0 1228 0 993Q0 872 68 757Q135 643 300 487L809 0L1190 317L941 536Q943 536 945 536Q946 536 948 536Q1144 536 1275 654Q1406 773 1406 973Q1406 1218 1211 1368Q1015 1519 699 1519ZM706 1104Q769 1104 810 1072Q850 1041 850 993Q850 944 809 913Q769 882 706 882Q642 882 601 913Q560 944 560 992Q560 1040 601 1072Q643 1104 706 1104Z"),
    // 7
    Digit(1271f, 24f, "M124 1202L572 473H0V0H1271V399L572 1479Z"),
    // 8
    Digit(1424f, 0f, "M714 1478Q390 1478 195 1358Q0 1238 0 1030Q0 911 73 819Q146 727 286 687Q199 657 138 581Q78 505 78 394Q78 211 244 106Q411 0 714 0Q1018 0 1182 106Q1346 211 1346 394Q1346 505 1286 581Q1226 657 1138 687Q1278 727 1351 819Q1424 911 1424 1030Q1424 1239 1230 1358Q1037 1478 714 1478ZM712 1101Q773 1101 812 1071Q851 1041 851 994Q851 945 812 913Q773 882 712 882Q651 882 612 913Q574 945 574 994Q574 1041 612 1071Q651 1101 712 1101ZM712 564Q765 564 799 537Q832 510 832 467Q832 425 799 398Q765 371 712 371Q659 371 625 398Q592 425 592 467Q592 510 625 537Q659 564 712 564Z"),
    // 9
    Digit(1406f, 0f, "M707 0Q1021 0 1213 146Q1406 291 1406 526Q1406 647 1339 762Q1271 876 1106 1032L597 1519L216 1202L465 983Q463 983 462 983Q460 983 458 983Q262 983 131 865Q0 746 0 546Q0 301 196 151Q391 0 707 0ZM700 415Q637 415 597 447Q556 478 556 526Q556 575 597 606Q638 637 700 637Q764 637 805 606Q846 575 846 527Q846 479 805 447Q764 415 700 415Z"),
)
