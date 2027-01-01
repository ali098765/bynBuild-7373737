package com.motarjama.cinema.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.TextView

/**
 * Pure Arabic cinema subtitle TextView: bold white fill with crisp black stroke outline,
 * 0% transparent background, RTL, max 2 lines.
 */
class OutlinedTextView(context: Context) : TextView(context) {

    private var drawingStroke = false

    init {
        textDirection = View.TEXT_DIRECTION_RTL
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setTypeface(Typeface.DEFAULT_BOLD)
        textSize = 25f
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
        setLineSpacing(2f, 1.15f)
        setPadding(24, 6, 24, 6)
    }

    override fun invalidate() {
        if (!drawingStroke) {
            super.invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (text.isNullOrEmpty()) return
        drawingStroke = true
        val prevColor = currentTextColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f
        paint.strokeJoin = Paint.Join.ROUND
        setTextColor(Color.BLACK)
        super.onDraw(canvas)

        paint.style = Paint.Style.FILL
        setTextColor(prevColor)
        super.onDraw(canvas)
        drawingStroke = false
    }
}
