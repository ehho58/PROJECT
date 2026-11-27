package com.example.bitenotifier

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** 監視領域を示す枠。アタリ検出中は塗りつぶして点滅させる。 */
class FrameView(context: Context) : View(context) {
    var region = RectF()
        set(v) { field = v; invalidate() }
    var alert = false
        set(v) { field = v; invalidate() }

    private val loc = IntArray(2)
    private val stroke = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.argb(200, 255, 200, 0)
    }
    private val fill = Paint().apply { color = Color.argb(110, 255, 40, 40) }

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(loc)
        canvas.save()
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
        if (alert) {
            canvas.drawRoundRect(region, 24f, 24f, fill)
            stroke.color = Color.RED
        } else {
            stroke.color = Color.argb(200, 255, 200, 0)
        }
        canvas.drawRoundRect(region, 24f, 24f, stroke)
        canvas.restore()
    }
}
