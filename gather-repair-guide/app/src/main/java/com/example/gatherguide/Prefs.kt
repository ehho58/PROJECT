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
    const val KEY_MODE = "mode"            // 作業モード: off（ガイドOFF）/ gather（採取）/ fish（釣り）
    const val KEY_REPAIR = "repair"        // true = 修理の割り込み中（作業モードは KEY_MODE のまま）
    const val KEY_REPAIR_STEP = "repairStep" // 修理モードの現在の手順（RepairStep の順番）
    const val KEY_AUTO_TAP = "autoTap"     // 赤枠が出たら自動でタップする
    const val KEY_TAP_WAIT = "tapWait"     // 赤枠が出てからタップするまでの最低待ち時間 ms
    const val KEY_TAP_JITTER = "tapJitter" // 待ち時間に足すランダムなずれの上限 ms
    const val KEY_FISH_TAP_WAIT = "fishTapWait"     // 釣り: アタリからタップまでの最低待ち時間 ms
    const val KEY_FISH_TAP_JITTER = "fishTapJitter" // 釣り: 待ち時間に足すランダムなずれの上限 ms
    const val KEY_FWD_HOLD = "fwdHold"     // 釣り: 黄色の枠のとき画面中央を上にずらして押し続ける時間 ms

    // 右下のボタン（方位磁石）とバッグのボタンの位置。中心は画面の幅・高さに対する ‰、半径は幅に対する ‰
    const val KEY_ACT_X = "actX"
    const val KEY_ACT_Y = "actY"
    const val KEY_ACT_R = "actR"
    const val KEY_BAG_X = "bagX"
    const val KEY_BAG_Y = "bagY"
    const val KEY_BAG_R = "bagR"

    // 釣り（アタリ通知）: 監視する色・許容範囲（RGB 距離）・しきい値（% ×10）・監視領域（画面に対する %）
    const val KEY_FISH_COLOR = "fishColor"
    const val KEY_FISH_TOL = "fishTol"
    const val KEY_FISH_TH = "fishTh"
    const val KEY_FISH_L = "fishL"
    const val KEY_FISH_T = "fishT"
    const val KEY_FISH_R = "fishR"
    const val KEY_FISH_B = "fishB"
    const val KEY_FISH_VIBRATE = "fishVibrate"
    const val KEY_FISH_SOUND = "fishSound"
    const val DEFAULT_FISH_COLOR = "#28C8EB"

    const val MODE_OFF = "off"       // ガイドOFF: 画面の読み取りも枠も出さない（起動時はこのモード）
    const val MODE_GATHER = "gather"
    const val MODE_FISH = "fish"
    const val MODE_QUEST = "quest"
    const val MODE_FISH2 = "fish2"      // 釣りモード改（釣り場を選んでから釣りへ誘導）
    const val KEY_FISH_SPOT = "fishSpot"     // 選んだ釣り場（FISH_SPOTS の番号）
    const val KEY_FISHK_STEP = "fishkStep"   // 釣りモード改の現在の手順（FishKStep の順番）

    /** 釣り場（名前・必要レベル・アイコン）。アイコンはゲーム画面から切り抜いたもの */
    class Spot(val name: String, val level: Int, val icon: Int)
    val FISH_SPOTS = listOf(
        Spot("小さな釣り場", 1, R.drawable.fish_spot_small),
        Spot("南側の城壁釣り場", 1, R.drawable.fish_spot_south),
        Spot("東側の城壁釣り場", 10, R.drawable.fish_spot_east),
        Spot("海辺の釣り場", 20, R.drawable.fish_spot_seaside),
        Spot("旧釣り場", 25, R.drawable.fish_spot_old),
        Spot("河口釣り場", 25, R.drawable.fish_spot_estuary),
    )

    // クエストモード
    const val KEY_QUEST_TYPE = "questType"   // gold（ゴールド収集）/ exp・deep・アルバイトは準備中
    const val QUEST_GOLD = "gold"
    const val KEY_GOLD_STEP = "goldStep"     // ゴールド収集の現在の手順（GoldStep の順番）
    const val KEY_GOLD_LOOT_WAIT = "goldLootWait" // ⑩ 戦利品を光らせるまでの秒数
    const val KEY_GOLD_COIN_MIN = "goldCoinMin"   // ⑪ 新しい任務を選ぶのに必要なコイン数

    const val DEFAULT_TARGET = "止血花"

    // 2560x1600（横画面）のスクリーンショットから計測した初期値
    val DEFAULTS = mapOf(
        KEY_WAIT to 10,
        KEY_INTERVAL to 500,
        KEY_TAP_WAIT to 1000,
        KEY_TAP_JITTER to 3000,
        KEY_FISH_TAP_WAIT to 0,     // 釣りは素早く: 既定は 0〜1 秒のあいだでタップ
        KEY_FISH_TAP_JITTER to 1000,
        KEY_FWD_HOLD to 1000,
        KEY_ACT_X to 940, KEY_ACT_Y to 905, KEY_ACT_R to 30,
        KEY_BAG_X to 845, KEY_BAG_Y to 916, KEY_BAG_R to 36,
        // アタリ通知と同じ初期値（アタリ時は一致 8.4%、待機中 0%）
        KEY_FISH_TOL to 50, KEY_FISH_TH to 30,
        KEY_FISH_L to 89, KEY_FISH_T to 83, KEY_FISH_R to 99, KEY_FISH_B to 98,
        KEY_GOLD_LOOT_WAIT to 10, KEY_GOLD_COIN_MIN to 20,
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

    fun mode(ctx: Context) = of(ctx).getString(KEY_MODE, MODE_OFF) ?: MODE_OFF
    /** モードを切り替えたら修理の割り込みは終了し、クエストは固定の並び順の先頭（ゴールド収集）の①から始める */
    fun setMode(ctx: Context, m: String) =
        of(ctx).edit().putString(KEY_MODE, m).putBoolean(KEY_REPAIR, false).putInt(KEY_REPAIR_STEP, 0)
            .putString(KEY_QUEST_TYPE, QUEST_GOLD).putInt(KEY_GOLD_STEP, 0).apply()
    fun isQuest(ctx: Context) = mode(ctx) == MODE_QUEST
    fun isFish2(ctx: Context) = mode(ctx) == MODE_FISH2

    fun spot(ctx: Context): Spot = FISH_SPOTS.getOrElse(of(ctx).getInt(KEY_FISH_SPOT, 1)) { FISH_SPOTS[1] }
    /** 釣り場を選んで釣りモード改を①から始める */
    fun startFish2(ctx: Context, spotIndex: Int) {
        setMode(ctx, MODE_FISH2)
        of(ctx).edit().putInt(KEY_FISH_SPOT, spotIndex).putInt(KEY_FISHK_STEP, 0).apply()
    }
    fun fishkStep(ctx: Context): Analyzer.FishKStep =
        Analyzer.FishKStep.entries.getOrElse(of(ctx).getInt(KEY_FISHK_STEP, 0)) { Analyzer.FishKStep.K1 }
    fun setFishkStep(ctx: Context, step: Analyzer.FishKStep) =
        of(ctx).edit().putInt(KEY_FISHK_STEP, step.ordinal).apply()

    fun goldStep(ctx: Context): Analyzer.GoldStep =
        Analyzer.GoldStep.entries.getOrElse(of(ctx).getInt(KEY_GOLD_STEP, 0)) { Analyzer.GoldStep.G1 }
    fun setGoldStep(ctx: Context, step: Analyzer.GoldStep) =
        of(ctx).edit().putInt(KEY_GOLD_STEP, step.ordinal).apply()
    fun isFish(ctx: Context) = mode(ctx) == MODE_FISH
    fun isOff(ctx: Context) = mode(ctx) == MODE_OFF

    fun modeName(ctx: Context) = when (mode(ctx)) {
        MODE_FISH -> "釣りモード"
        MODE_GATHER -> "採取モード"
        MODE_QUEST -> "クエスト：ゴールド収集"
        MODE_FISH2 -> "釣り改：${spot(ctx).name}"
        else -> "ガイドOFF"
    }

    fun fishColorString(ctx: Context) = of(ctx).getString(KEY_FISH_COLOR, DEFAULT_FISH_COLOR) ?: DEFAULT_FISH_COLOR
    fun fishColor(ctx: Context): Int = parseColor(fishColorString(ctx)) ?: parseColor(DEFAULT_FISH_COLOR)!!

    fun parseColor(raw: String): Int? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("#")) s = "#$s"
        if (s.length == 4) s = "#" + s.drop(1).map { "$it$it" }.joinToString("")
        return try {
            android.graphics.Color.parseColor(s) or 0xFF000000.toInt()
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun putInt(ctx: Context, key: String, v: Int) = of(ctx).edit().putInt(key, v).apply()
    fun putBool(ctx: Context, key: String, v: Boolean) = of(ctx).edit().putBoolean(key, v).apply()
    fun putString(ctx: Context, key: String, v: String) = of(ctx).edit().putString(key, v).apply()

    fun target(ctx: Context) = (of(ctx).getString(KEY_TARGET, DEFAULT_TARGET) ?: "").trim()
}
