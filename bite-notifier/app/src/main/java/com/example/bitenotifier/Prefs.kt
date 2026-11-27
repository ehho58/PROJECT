package com.example.bitenotifier

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color

object Prefs {
    private const val NAME = "settings"

    const val KEY_ACTIVE = "active"
    const val KEY_COLOR = "color"          // 監視する色
    const val KEY_TOLERANCE = "tolerance"  // RGB 距離 0..150
    const val KEY_THRESHOLD = "threshold"  // 領域内の一致割合 % (0.1 刻み、×10 で保存)
    const val KEY_LEFT = "left"            // 領域（画面に対する %）
    const val KEY_TOP = "top"
    const val KEY_RIGHT = "right"
    const val KEY_BOTTOM = "bottom"
    const val KEY_INTERVAL = "interval"    // 監視間隔 ms
    const val KEY_VIBRATE = "vibrate"
    const val KEY_SOUND = "sound"
    const val KEY_FRAME = "frame"          // 監視領域に枠を表示
    const val KEY_AUTO_TAP = "auto_tap"    // 検出時（枠が赤くなったとき）に自動タップ
    const val KEY_TAP_DELAY = "tap_delay"  // 検出からタップまでの待ち時間 ms
    const val KEY_TAP_JITTER = "tap_jitter" // 待ち時間に足すランダムなずれの上限 ms

    // 初期値: 横画面の右下のボタン付近、アタリ時の水色
    val DEFAULTS = mapOf(
        KEY_TOLERANCE to 50,
        KEY_THRESHOLD to 30,   // 3.0%
        KEY_LEFT to 89, KEY_TOP to 83, KEY_RIGHT to 99, KEY_BOTTOM to 98,
        KEY_INTERVAL to 150,
        KEY_TAP_DELAY to 0,
        KEY_TAP_JITTER to 1000,
    )
    const val DEFAULT_COLOR = "#28C8EB"

    fun of(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun int(ctx: Context, key: String) = of(ctx).getInt(key, DEFAULTS.getValue(key))
    fun bool(ctx: Context, key: String, def: Boolean) = of(ctx).getBoolean(key, def)

    fun isActive(ctx: Context) = bool(ctx, KEY_ACTIVE, false)
    fun setActive(ctx: Context, v: Boolean) = of(ctx).edit().putBoolean(KEY_ACTIVE, v).apply()

    fun colorString(ctx: Context) = of(ctx).getString(KEY_COLOR, DEFAULT_COLOR) ?: DEFAULT_COLOR
    fun color(ctx: Context): Int = parseColor(colorString(ctx)) ?: parseColor(DEFAULT_COLOR)!!

    fun parseColor(raw: String): Int? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("#")) s = "#$s"
        if (s.length == 4) s = "#" + s.drop(1).map { "$it$it" }.joinToString("")
        return try {
            Color.parseColor(s) or 0xFF000000.toInt()
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
