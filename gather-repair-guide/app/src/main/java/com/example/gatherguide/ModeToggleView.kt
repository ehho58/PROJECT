package com.example.gatherguide

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView

/**
 * 画面中央上部に出すモード表示。タップで採取モード／修理モードを切り替える。
 * このビューは自分のオーバーレイ上のボタンで、ゲームへのタップは行わない。
 */
class ModeToggleView(context: Context, private val onToggle: () -> Unit) : TextView(context) {

    init {
        gravity = Gravity.CENTER
        textSize = 15f
        setTextColor(Color.WHITE)
        val h = dp(16); val v = dp(6)
        setPadding(h, v, h, v)
        setOnClickListener { onToggle() }
    }

    fun setRepair(repair: Boolean, stepLabel: String = "") {
        text = if (repair) "🔧 修理モード $stepLabel  ⇄" else "⛏ 採取モード  ⇄"
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(if (repair) Color.argb(215, 230, 110, 20) else Color.argb(215, 30, 150, 90))
            setStroke(dp(2), Color.argb(230, 255, 255, 255))
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()
}
