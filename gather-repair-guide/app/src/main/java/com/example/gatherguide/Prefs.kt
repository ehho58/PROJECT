package com.example.gatherguide

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "settings"

    const val KEY_ACTIVE = "active"
    const val KEY_TARGET = "target"        // 探すアイテム名
    const val KEY_WAIT = "wait"            // 方位磁石になってから枠を出すまでの秒数
    const val KEY_INTERVAL = "interval"    // 監視間隔 ms
    const val KEY_SHOW_AREAS = "showAreas" // 判定領域を表示（調整用）
    const val KEY_REPAIR = "repair"        // true = 修理モード / false = 採取モード
    const val KEY_REPAIR_STEP = "repairStep" // 修理モードの現在の手順（RepairStep の順番）
    const val KEY_AUTO_TAP = "autoTap"     // 赤枠が出たら自動でタップする
    const val KEY_TAP_WAIT = "tapWait"     // 赤枠が出てからタップするまでの最低待ち時間 ms
    const val KEY_TAP_JITTER = "tapJitter" // 待ち時間に足すランダムなずれの上限 ms

    // 右下のボタン（方位磁石）とバッグのボタンの位置。中心は画面の幅・高さに対する ‰、半径は幅に対する ‰
    const val KEY_ACT_X = "actX"
    const val KEY_ACT_Y = "actY"
    const val KEY_ACT_R = "actR"
    const val KEY_BAG_X = "bagX"
    const val KEY_BAG_Y = "bagY"
    const val KEY_BAG_R = "bagR"

    const val DEFAULT_TARGET = "止血花"

    // 2560x1600（横画面）のスクリーンショットから計測した初期値
    val DEFAULTS = mapOf(
        KEY_WAIT to 10,
        KEY_INTERVAL to 500,
        KEY_TAP_WAIT to 1000,
        KEY_TAP_JITTER to 3000,
        KEY_ACT_X to 940, KEY_ACT_Y to 905, KEY_ACT_R to 30,
        KEY_BAG_X to 845, KEY_BAG_Y to 916, KEY_BAG_R to 36,
    )

    fun of(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun int(ctx: Context, key: String) = of(ctx).getInt(key, DEFAULTS.getValue(key))
    fun bool(ctx: Context, key: String, def: Boolean) = of(ctx).getBoolean(key, def)

    fun isActive(ctx: Context) = bool(ctx, KEY_ACTIVE, false)
    fun setActive(ctx: Context, v: Boolean) = of(ctx).edit().putBoolean(KEY_ACTIVE, v).apply()

    fun isRepair(ctx: Context) = bool(ctx, KEY_REPAIR, false)
    /** 修理モードに入るときは必ず①から始める */
    fun setRepair(ctx: Context, v: Boolean) =
        of(ctx).edit().putBoolean(KEY_REPAIR, v).putInt(KEY_REPAIR_STEP, 0).apply()

    fun repairStep(ctx: Context): Analyzer.RepairStep =
        Analyzer.RepairStep.entries.getOrElse(of(ctx).getInt(KEY_REPAIR_STEP, 0)) { Analyzer.RepairStep.S1 }

    fun setRepairStep(ctx: Context, step: Analyzer.RepairStep) =
        of(ctx).edit().putInt(KEY_REPAIR_STEP, step.ordinal).apply()

    fun target(ctx: Context) = (of(ctx).getString(KEY_TARGET, DEFAULT_TARGET) ?: "").trim()
}
