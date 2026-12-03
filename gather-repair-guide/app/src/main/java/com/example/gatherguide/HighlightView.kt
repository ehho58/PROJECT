package com.example.gatherguide

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** 次に押す場所を赤枠で点滅表示する全画面ビュー（タッチは素通し）。座標は画面座標。 */
class HighlightView(context: Context) : View(context) {

    private var targets: List<RectF> = emptyList()
    /** 黄色の枠（注意を促す表示。例: 釣りで方位磁石に戻ったとき） */
    private var yellowTargets: List<RectF> = emptyList()
    private val yellow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f
        color = Color.rgb(255, 215, 0)
    }
    private val yellowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 215, 0) }
    private var debugCircles: List<Pair<RectF, Boolean>> = emptyList()
    private var blinkOn = true
    private val loc = IntArray(2)

    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10f
        color = Color.rgb(255, 30, 30)
    }
    private val redFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 0, 0) }
    private val debug = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val blink = object : Runnable {
        override fun run() {
            blinkOn = !blinkOn
            invalidate()
            postDelayed(this, 400)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(blink)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blink)
        super.onDetachedFromWindow()
    }

    fun show(rects: List<RectF>, circles: List<Pair<RectF, Boolean>>, yellowRects: List<RectF> = emptyList()) {
        targets = rects
        yellowTargets = yellowRects
        debugCircles = circles
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(loc)
        canvas.save()
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
        for ((r, hit) in debugCircles) {
            debug.color = if (hit) Color.rgb(0, 230, 120) else Color.argb(200, 255, 200, 0)
            canvas.drawOval(r, debug)
        }
        if (blinkOn) {
            for (r in targets) {
                canvas.drawRoundRect(r, 20f, 20f, redFill)
                canvas.drawRoundRect(r, 20f, 20f, red)
            }
            for (r in yellowTargets) {
                canvas.drawRoundRect(r, 20f, 20f, yellowFill)
                canvas.drawRoundRect(r, 20f, 20f, yellow)
            }
        }
        canvas.restore()
    }
}
