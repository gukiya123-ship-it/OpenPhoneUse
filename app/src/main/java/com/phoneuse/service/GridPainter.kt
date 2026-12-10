package com.phoneuse.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.phoneuse.screen.GridLines

/**
 * Draws the pixel coordinate grid (see [GridLines]) onto a screenshot, in place.
 *
 * The shot may be scaled down from the display; [scale] is bitmap pixels per display pixel, so a line labelled 540
 * sits at the real column 540 the model has to pass to tap. The labels are drawn on a dark plate at the top edge and
 * the left edge, out of the way of the middle of the screen.
 */
object GridPainter {
    private val LINE: Int = 0x4033B5FF
    private val LABEL_BG: Int = 0xB3000000.toInt()
    private val LABEL_TEXT: Int = 0xFFFFFFFF.toInt()

    fun paint(bitmap: Bitmap, scale: Float, step: Int = GridLines.stepFor(maxOf(bitmap.width, bitmap.height))) {
        if (!bitmap.isMutable || scale <= 0f) return
        val canvas = Canvas(bitmap)
        val textSize = (maxOf(bitmap.width, bitmap.height) / 55f).coerceIn(10f, 26f)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LABEL_TEXT
            this.textSize = textSize
            isFakeBoldText = true
        }
        val plate = Paint().apply { color = LABEL_BG }
        val line = Paint().apply {
            color = LINE
            strokeWidth = maxOf(1f, textSize / 12)
        }
        // Display pixels, so both axes share one step and the squares stay square.
        val displayW = (bitmap.width / scale).toInt()
        val displayH = (bitmap.height / scale).toInt()
        val xs = GridLines.marks(displayW, step)
        val ys = GridLines.marks(displayH, step)
        for (x in xs) {
            val px = x * scale
            canvas.drawLine(px, 0f, px, bitmap.height.toFloat(), line)
        }
        for (y in ys) {
            val py = y * scale
            canvas.drawLine(0f, py, bitmap.width.toFloat(), py, line)
        }
        // Values down the left edge and across the top edge, each on its own plate so it stays readable over content.
        val pad = textSize / 3f
        val h = textSize + 2 * pad
        for (y in ys) {
            val label = GridLines.label(y)
            val w = text.measureText(label) + 2 * pad
            val top = (y * scale + 1f).coerceAtMost(bitmap.height - h)
            canvas.drawRect(RectF(0f, top, w, top + h), plate)
            canvas.drawText(label, pad, top + h - pad - text.descent() / 2, text)
        }
        for (x in xs) {
            val label = GridLines.label(x)
            val w = text.measureText(label) + 2 * pad
            val left = (x * scale + 1f).coerceAtMost(bitmap.width - w)
            canvas.drawRect(RectF(left, 0f, left + w, h), plate)
            canvas.drawText(label, left + pad, h - pad - text.descent() / 2, text)
        }
    }
}
