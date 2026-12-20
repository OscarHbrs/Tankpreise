package de.oscarhbrs.tankpreise

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils

object PriceColors {
    val GREY: Int = Color.rgb(158, 158, 158)
    val GOLD: Int = Color.rgb(249, 168, 37)

    /** Günstigster Preis = grün, teuerster = rot, dazwischen über gelb/orange. */
    fun color(price: Double, min: Double, max: Double): Int {
        val t = if (max - min < 0.0005) 0.0 else ((price - min) / (max - min)).coerceIn(0.0, 1.0)
        val hue = (120.0 * (1.0 - t)).toFloat()
        return Color.HSVToColor(floatArrayOf(hue, 0.80f, 0.85f))
    }

    fun textColorFor(background: Int): Int =
        if (ColorUtils.calculateLuminance(background) > 0.45) Color.BLACK else Color.WHITE
}

/** Zeichnet die kleinen Preis-Fähnchen für die Karte. */
class MarkerIconFactory(private val res: Resources) {
    private val density = res.displayMetrics.density
    private val cache = HashMap<String, Bitmap>()

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** Liefert einen eindeutigen Bildnamen und das passende Bitmap für die Karte. */
    fun get(text: String, background: Int, favorite: Boolean, selected: Boolean): Pair<String, Bitmap> {
        val key = "price_${text}_${Integer.toHexString(background)}_${favorite}_$selected"
        val bitmap = cache[key] ?: draw(text, background, favorite, selected).also {
            if (cache.size > 800) cache.clear()
            cache[key] = it
        }
        return key to bitmap
    }

    private fun draw(text: String, background: Int, favorite: Boolean, selected: Boolean): Bitmap {
        val label = if (favorite) "★ $text" else text
        val strokeWidth = (if (selected) 3f else 1.2f) * density
        val padH = 7f * density
        val padV = 3.5f * density
        val pointer = 6f * density
        val fm = textPaint.fontMetrics
        val textHeight = fm.descent - fm.ascent
        val margin = strokeWidth

        val bodyW = textPaint.measureText(label) + 2 * padH
        val bodyH = textHeight + 2 * padV
        val w = (bodyW + 2 * margin).toInt() + 1
        val h = (bodyH + pointer + 2 * margin).toInt() + 1

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.density = res.displayMetrics.densityDpi
        val canvas = Canvas(bitmap)

        val body = Path().apply {
            addRoundRect(RectF(margin, margin, margin + bodyW, margin + bodyH), 7f * density, 7f * density, Path.Direction.CW)
        }
        val cx = margin + bodyW / 2f
        val tip = Path().apply {
            moveTo(cx - pointer, margin + bodyH - 1f)
            lineTo(cx, margin + bodyH + pointer)
            lineTo(cx + pointer, margin + bodyH - 1f)
            close()
        }
        body.op(tip, Path.Op.UNION)

        fillPaint.color = background
        canvas.drawPath(body, fillPaint)
        strokePaint.strokeWidth = strokeWidth
        strokePaint.color = if (selected) Color.BLACK else Color.argb(110, 0, 0, 0)
        canvas.drawPath(body, strokePaint)

        textPaint.color = PriceColors.textColorFor(background)
        canvas.drawText(label, margin + padH, margin + padV - fm.ascent, textPaint)
        return bitmap
    }
}
