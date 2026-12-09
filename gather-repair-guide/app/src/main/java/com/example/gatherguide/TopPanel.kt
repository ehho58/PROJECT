package com.example.gatherguide

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * 画面中央上部のオーバーレイ。
 *  [ モード表示 ▼ ][ ☰ ]
 *  - モード表示をタップ → モードの一覧（採取／釣り／クエスト〈準備中〉）
 *  - ☰ をタップ → メニュー（もう一度タップ・メニューの外をタップ・「閉じる」で閉じる）
 * どちらも自分のオーバーレイ上の操作で、ゲームへのタップは行わない。
 */
class TopPanel(context: Context, private val host: Host) : LinearLayout(context) {

    interface Host {
        /** メニューや一覧の開閉（開いている間は赤枠を隠す） */
        fun onOpenChanged(open: Boolean)
        /** 文字入力のためにウィンドウがキーボード入力を受けられるようにする */
        fun setFocusable(focusable: Boolean)
        fun openSettings()
    }

    private val ctx = context
    private val modePill = TextView(context)
    private val menuButton = MenuIcon(context)
    private val picker = LinearLayout(context)
    private val menuScroll = MaxHeightScroll(context)
    /** 釣りモード改の釣り場の選択画面 */
    private val spotScroll = MaxHeightScroll(context)
    private val spotBody = LinearLayout(context)
    private var spotSelected = 1
    private val menuBody = LinearLayout(context)
    private var headerNow: TextView? = null

    private val refresher = object : Runnable {
        override fun run() {
            headerNow?.text = nowText()
            postDelayed(this, 300)
        }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL

        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modePill.apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            setOnClickListener { togglePicker() }
        }
        menuButton.setOnClickListener { toggleMenu() }
        bar.addView(modePill)
        bar.addView(menuButton, LayoutParams(dp(36), dp(36)).apply { marginStart = dp(8) })
        addView(bar)

        picker.apply {
            orientation = VERTICAL
            visibility = GONE
            background = panelBg()
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        addView(picker, LayoutParams(dp(260), WRAP_CONTENT).apply { topMargin = dp(6) })

        menuBody.apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }
        menuScroll.apply {
            visibility = GONE
            background = panelBg()
            addView(menuBody, MATCH_PARENT, WRAP_CONTENT)
        }
        addView(menuScroll, LayoutParams(dp(380), WRAP_CONTENT).apply { topMargin = dp(6) })

        spotBody.apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        spotScroll.apply {
            visibility = GONE
            background = panelBg()
            addView(spotBody, MATCH_PARENT, WRAP_CONTENT)
        }
        addView(spotScroll, LayoutParams(dp(440), WRAP_CONTENT).apply { topMargin = dp(6) })
        refreshBar()
    }

    val isOpen get() = picker.visibility == VISIBLE || menuScroll.visibility == VISIBLE || spotScroll.visibility == VISIBLE

    // ------------------------------------------------------------------ bar

    fun refreshBar() {
        val repair = Prefs.isRepair(ctx)
        val name = Prefs.modeName(ctx)
        modePill.text = if (repair) "$name（修理${Prefs.repairStep(ctx).label}）▼" else "$name ▼"
        modePill.background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(modeColor())
            setStroke(dp(2), Color.argb(230, 255, 255, 255))
        }
        menuButton.inverted = menuScroll.visibility == VISIBLE
        if (menuScroll.visibility == VISIBLE) buildMenu()
        if (picker.visibility == VISIBLE) buildPicker()
    }

    private fun modeColor() = when {
        Prefs.isRepair(ctx) -> Color.argb(225, 230, 110, 20)
        Prefs.isFish(ctx) -> Color.argb(225, 40, 120, 220)
        Prefs.isQuest(ctx) -> Color.argb(225, 130, 80, 210)
        Prefs.isFish2(ctx) -> Color.argb(225, 20, 150, 160)
        Prefs.isOff(ctx) -> Color.argb(225, 100, 104, 118)
        else -> Color.argb(225, 30, 150, 90)
    }

    // ------------------------------------------------------------------ open / close

    private fun togglePicker() {
        if (picker.visibility == VISIBLE) closeAll() else {
            closeMenu()
            buildPicker()
            picker.visibility = VISIBLE
            host.onOpenChanged(true)
        }
    }

    private fun toggleMenu() {
        if (menuScroll.visibility == VISIBLE) closeAll() else {
            picker.visibility = GONE
            buildMenu()
            menuScroll.visibility = VISIBLE
            removeCallbacks(refresher); post(refresher)
            refreshBar()
            host.onOpenChanged(true)
        }
    }

    private fun closeMenu() {
        endEditing()
        menuScroll.visibility = GONE
        removeCallbacks(refresher)
        menuButton.inverted = false
    }

    fun closeAll() {
        picker.visibility = GONE
        spotScroll.visibility = GONE
        closeMenu()
        refreshBar()
        host.onOpenChanged(false)
    }

    /** メニューの外をタップしたら閉じる（FLAG_WATCH_OUTSIDE_TOUCH で届く） */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (isOpen) closeAll()
            return false
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && isOpen) {
            closeAll(); return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------------ mode picker

    private fun buildPicker() {
        picker.removeAllViews()
        val cur = Prefs.mode(ctx)
        fun item(label: String, mode: String?, color: Int) {
            val selected = mode == cur
            picker.addView(TextView(ctx).apply {
                text = (if (selected) "✓ " else "　 ") + label
                textSize = 16f
                setTextColor(if (mode == null) Color.rgb(140, 145, 160) else Color.WHITE)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                if (selected) background = rounded(color, 12)
                if (mode != null) setOnClickListener {
                    if (mode != cur) Prefs.setMode(ctx, mode)
                    closeAll()
                }
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        item("ガイドOFF", Prefs.MODE_OFF, Color.rgb(100, 104, 118))
        item("採取モード", Prefs.MODE_GATHER, Color.rgb(30, 150, 90))
        item("釣りモード", Prefs.MODE_FISH, Color.rgb(40, 120, 220))
        // 釣りモード改: 選ぶと釣り場の選択画面を開く
        picker.addView(TextView(ctx).apply {
            val selected = cur == Prefs.MODE_FISH2
            text = (if (selected) "✓ " else "　 ") + "釣りモード改（釣り場を選ぶ）"
            textSize = 16f; setTextColor(Color.WHITE)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            if (selected) background = rounded(Color.rgb(20, 150, 160), 12)
            setOnClickListener { openSpotPicker() }
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        // クエストモード: タップで種類を下に開く（準備中の種類は選べない）
        picker.addView(TextView(ctx).apply {
            text = "　 クエストモード  " + if (questExpanded) "▲" else "▼"
            textSize = 16f; setTextColor(Color.WHITE)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener { questExpanded = !questExpanded; buildPicker() }
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (questExpanded) {
            fun sub(label: String, enabled: Boolean) {
                val selected = enabled && cur == Prefs.MODE_QUEST
                picker.addView(TextView(ctx).apply {
                    text = (if (selected) "✓ " else "└ ") + label + if (enabled) "" else "（準備中）"
                    textSize = 15f
                    setTextColor(if (enabled) Color.WHITE else Color.rgb(140, 145, 160))
                    setPadding(dp(14), dp(9), dp(14), dp(9))
                    if (selected) background = rounded(Color.rgb(130, 80, 210), 12)
                    if (enabled) setOnClickListener {
                        if (cur != Prefs.MODE_QUEST) Prefs.setMode(ctx, Prefs.MODE_QUEST)
                        closeAll()
                    }
                }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { marginStart = dp(24) })
            }
            sub("ゴールド収集", true)
            sub("経験値収集", false)
            sub("深部クエスト", false)
            sub("アルバイト", false)
        }
    }

    private var questExpanded = false

    // ------------------------------------------------------------------ menu

    private var editing: EditText? = null

    private fun nowText(): String {
        if (Prefs.isOff(ctx)) return "現在：ガイドOFF（何もしていません）"
        return "現在：${Prefs.modeName(ctx)}（${Live.step}）" + if (Live.detail.isNotEmpty()) "\n${Live.detail}" else ""
    }

    fun buildMenu() {
        // 入力中は作り直さない（入力中の文字が消えるため）
        if (editing != null) return
        menuBody.removeAllViews()

        // 1. ヘッダー
        menuBody.addView(TextView(ctx).apply { text = "メニュー"; textSize = 18f; setTextColor(Color.WHITE) })
        headerNow = TextView(ctx).apply {
            text = nowText(); textSize = 13f; setTextColor(Color.rgb(190, 200, 215))
            setPadding(0, dp(2), 0, dp(6))
        }
        menuBody.addView(headerNow)

        // 2. 作業モード
        section("作業モード")
        val modes = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        fun modeBtn(label: String, mode: String?, color: Int, onClick: (() -> Unit)? = null) {
            val selected = mode == Prefs.mode(ctx)
            modes.addView(TextView(ctx).apply {
                text = if (mode == null) "$label\n準備中" else label
                gravity = Gravity.CENTER
                textSize = if (mode == null) 12f else 15f
                setTextColor(if (mode == null) Color.rgb(140, 145, 160) else Color.WHITE)
                setPadding(0, dp(8), 0, dp(8))
                background = rounded(if (selected) color else Color.rgb(60, 64, 80), 10)
                if (mode != null) setOnClickListener {
                    if (onClick != null) onClick() else if (!selected) Prefs.setMode(ctx, mode)
                }
            }, LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) })
        }
        modeBtn("OFF", Prefs.MODE_OFF, Color.rgb(100, 104, 118))
        modeBtn("採取", Prefs.MODE_GATHER, Color.rgb(30, 150, 90))
        modeBtn("釣り", Prefs.MODE_FISH, Color.rgb(40, 120, 220))
        modeBtn("釣り改", Prefs.MODE_FISH2, Color.rgb(20, 150, 160)) { openSpotPicker() }
        modeBtn("クエスト", Prefs.MODE_QUEST, Color.rgb(130, 80, 210))
        menuBody.addView(modes)

        // 3. モード別の設定
        if (Prefs.isOff(ctx)) {
            // ガイドOFF: モード別の設定と修理は表示しない
        } else if (Prefs.isQuest(ctx)) {
            section("クエストの種類")
            val types = LinearLayout(ctx).apply { orientation = HORIZONTAL }
            fun typeBtn(label: String, enabled: Boolean) {
                types.addView(TextView(ctx).apply {
                    text = if (enabled) label else "$label\n準備中"
                    gravity = Gravity.CENTER
                    textSize = if (enabled) 14f else 12f
                    setTextColor(if (enabled) Color.WHITE else Color.rgb(140, 145, 160))
                    setPadding(0, dp(8), 0, dp(8))
                    background = rounded(if (enabled) Color.rgb(130, 80, 210) else Color.rgb(60, 64, 80), 10)
                }, LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
            }
            typeBtn("ゴールド収集", true)
            typeBtn("経験値収集", false)
            typeBtn("深部クエスト", false)
            typeBtn("アルバイト", false)
            menuBody.addView(types)

            section("ゴールド収集の設定")
            stepperRow("戦利品を光らせるまで", { "${Prefs.int(ctx, Prefs.KEY_GOLD_LOOT_WAIT)} 秒" }) { d ->
                Prefs.putInt(ctx, Prefs.KEY_GOLD_LOOT_WAIT, (Prefs.int(ctx, Prefs.KEY_GOLD_LOOT_WAIT) + d).coerceIn(1, 60))
            }
            stepperRow("新しい任務に必要なコイン", { "${Prefs.int(ctx, Prefs.KEY_GOLD_COIN_MIN)} 枚" }) { d ->
                Prefs.putInt(ctx, Prefs.KEY_GOLD_COIN_MIN, (Prefs.int(ctx, Prefs.KEY_GOLD_COIN_MIN) + d).coerceIn(1, 999))
            }
            // 読み取りに失敗して進めないとき用に、手順を手動で動かす
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(label("手順"), LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(smallBtn("◀") { Prefs.goldStep(ctx).prev?.let { Prefs.setGoldStep(ctx, it) } })
            row.addView(smallBtn(Prefs.goldStep(ctx).label, Color.rgb(130, 80, 210)) {})
            row.addView(smallBtn("▶") { Prefs.goldStep(ctx).next?.let { Prefs.setGoldStep(ctx, it) } })
            row.addView(smallBtn("①から") { Prefs.setGoldStep(ctx, Analyzer.GoldStep.G1) })
            menuBody.addView(row, LayoutParams(MATCH_PARENT, dp(52)))
        } else if (Prefs.isFish2(ctx)) {
            section("釣り改の設定")
            val spotRow = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            spotRow.addView(label("釣り場"), LayoutParams(0, WRAP_CONTENT, 1f))
            spotRow.addView(TextView(ctx).apply { text = Prefs.spot(ctx).name; textSize = 14f; setTextColor(Color.WHITE) })
            spotRow.addView(smallBtn("変更") { openSpotPicker() })
            menuBody.addView(spotRow, LayoutParams(MATCH_PARENT, dp(52)))
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(label("手順"), LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(smallBtn("◀") { Prefs.fishkStep(ctx).prev?.let { Prefs.setFishkStep(ctx, it) } })
            row.addView(smallBtn(Prefs.fishkStep(ctx).label, Color.rgb(20, 150, 160)) {})
            row.addView(smallBtn("▶") { Prefs.fishkStep(ctx).next?.let { Prefs.setFishkStep(ctx, it) } })
            row.addView(smallBtn("①から") { Prefs.setFishkStep(ctx, Analyzer.FishKStep.K1) })
            menuBody.addView(row, LayoutParams(MATCH_PARENT, dp(52)))
            fishSettings()
        } else if (Prefs.isFish(ctx)) {
            fishSettings()
        } else {
            section("採取の設定")
            textRow("探すアイテム名", Prefs.target(ctx), InputType.TYPE_CLASS_TEXT) { v ->
                Prefs.putString(ctx, Prefs.KEY_TARGET, v.trim()); true
            }
            stepperRow("バッグを光らせるまで", { "${Prefs.int(ctx, Prefs.KEY_WAIT)} 秒" }) { d ->
                Prefs.putInt(ctx, Prefs.KEY_WAIT, (Prefs.int(ctx, Prefs.KEY_WAIT) + d).coerceIn(1, 60))
            }
        }

        // 4. 修理
        // ガイドOFF・クエストでは修理は表示しない
        val noRepair = Prefs.isOff(ctx) || Prefs.isQuest(ctx)
        if (!noRepair) section("修理（道具が壊れたら自動で割り込み）")
        if (noRepair) {
            // 表示しない
        } else if (Prefs.isRepair(ctx)) {
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(label("修理の手順"), LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(smallBtn("◀") { Prefs.repairStep(ctx).prev?.let { Prefs.setRepairStep(ctx, it) } })
            row.addView(smallBtn(Prefs.repairStep(ctx).label, Color.rgb(230, 110, 20)) {})
            row.addView(smallBtn("▶") { Prefs.repairStep(ctx).next?.let { Prefs.setRepairStep(ctx, it) } })
            row.addView(smallBtn("①から") { Prefs.setRepairStep(ctx, Analyzer.RepairStep.S1) })
            menuBody.addView(row, LayoutParams(MATCH_PARENT, dp(52)))
            menuBody.addView(wideBtn("修理を終了", Color.rgb(150, 60, 40)) { Prefs.setRepair(ctx, false) })
        } else {
            menuBody.addView(wideBtn("修理を開始", Color.rgb(230, 110, 20)) { Prefs.setRepair(ctx, true) })
        }

        // 5. 共通設定
        section("共通設定")
        switchRow("赤枠を自動でタップ", Prefs.bool(ctx, Prefs.KEY_AUTO_TAP, false)) { Prefs.putBool(ctx, Prefs.KEY_AUTO_TAP, it) }
        switchRow("判定位置を表示", Prefs.bool(ctx, Prefs.KEY_SHOW_AREAS, false)) { Prefs.putBool(ctx, Prefs.KEY_SHOW_AREAS, it) }
        val settings = LinearLayout(ctx).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { closeAll(); host.openSettings() }
        }
        settings.addView(label("設定画面を開く"), LayoutParams(0, WRAP_CONTENT, 1f))
        settings.addView(TextView(ctx).apply { text = "＞"; textSize = 18f; setTextColor(Color.rgb(190, 200, 215)) })
        menuBody.addView(settings, LayoutParams(MATCH_PARENT, dp(48)))

        // 6. 閉じる
        menuBody.addView(wideBtn("閉じる", Color.rgb(70, 74, 92)) { closeAll() }, LayoutParams(MATCH_PARENT, dp(44)).apply { topMargin = dp(10) })
    }


    /** 釣りの設定（釣りモードと釣りモード改で共通） */
    private fun fishSettings() {
        section("釣りの設定（アタリ通知）")
        textRow("監視する色", Prefs.fishColorString(ctx), InputType.TYPE_CLASS_TEXT, swatch = true) { v ->
            if (Prefs.parseColor(v) != null) { Prefs.putString(ctx, Prefs.KEY_FISH_COLOR, v.trim()); true } else false
        }
        stepperRow("しきい値", { "%.1f %%".format(Prefs.int(ctx, Prefs.KEY_FISH_TH) / 10f) }) { d ->
            Prefs.putInt(ctx, Prefs.KEY_FISH_TH, (Prefs.int(ctx, Prefs.KEY_FISH_TH) + d * 5).coerceIn(5, 300))
        }
        switchRow("振動で知らせる", Prefs.bool(ctx, Prefs.KEY_FISH_VIBRATE, true)) { Prefs.putBool(ctx, Prefs.KEY_FISH_VIBRATE, it) }
        switchRow("音で知らせる", Prefs.bool(ctx, Prefs.KEY_FISH_SOUND, true)) { Prefs.putBool(ctx, Prefs.KEY_FISH_SOUND, it) }
    }

    // ------------------------------------------------------------------ spot picker（釣りモード改）

    private fun openSpotPicker() {
        picker.visibility = GONE
        closeMenu()
        spotSelected = if (Prefs.isFish2(ctx)) Prefs.FISH_SPOTS.indexOf(Prefs.spot(ctx)) else 1
        buildSpotPicker()
        spotScroll.visibility = VISIBLE
        host.onOpenChanged(true)
    }

    private fun buildSpotPicker() {
        spotBody.removeAllViews()
        spotBody.addView(TextView(ctx).apply { text = "釣り場を選んでください"; textSize = 18f; setTextColor(Color.WHITE) })
        spotBody.addView(TextView(ctx).apply {
            text = "選んだ釣り場で釣りモード改を始めます"; textSize = 13f; setTextColor(Color.rgb(190, 200, 215))
            setPadding(0, dp(2), 0, dp(8))
        })
        Prefs.FISH_SPOTS.forEachIndexed { i, sp ->
            val selected = i == spotSelected
            val row = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(6), dp(14), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (selected) Color.rgb(20, 120, 130) else Color.rgb(50, 54, 68))
                    if (selected) setStroke(dp(2), Color.rgb(80, 220, 230))
                }
                setOnClickListener { spotSelected = i; buildSpotPicker() }
            }
            row.addView(android.widget.ImageView(ctx).apply { setImageResource(sp.icon) }, LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
            row.addView(TextView(ctx).apply { text = sp.name; textSize = 16f; setTextColor(Color.WHITE) }, LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(TextView(ctx).apply { text = "Lv.${sp.level}"; textSize = 14f; setTextColor(Color.rgb(190, 200, 215)) })
            spotBody.addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        val buttons = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        buttons.addView(wideBtn("キャンセル", Color.rgb(70, 74, 92)) { closeAll() }, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        buttons.addView(wideBtn("この釣り場で開始", Color.rgb(20, 150, 160)) {
            Prefs.startFish2(ctx, spotSelected)
            closeAll()
        }, LayoutParams(0, dp(44), 1f))
        spotBody.addView(buttons, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    // ------------------------------------------------------------------ text input

    private fun startEditing(et: EditText) {
        editing = et
        host.setFocusable(true)
        et.isFocusableInTouchMode = true
        et.requestFocus()
        et.post {
            ctx.getSystemService(InputMethodManager::class.java).showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun endEditing() {
        val et = editing ?: return
        editing = null
        ctx.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(et.windowToken, 0)
        et.clearFocus()
        host.setFocusable(false)
    }

    // ------------------------------------------------------------------ row helpers

    private fun section(title: String) {
        menuBody.addView(TextView(ctx).apply {
            text = title; textSize = 12f; setTextColor(Color.rgb(150, 160, 180))
            setPadding(0, dp(12), 0, dp(4))
        })
    }

    private fun label(t: String) = TextView(ctx).apply { text = t; textSize = 15f; setTextColor(Color.WHITE) }

    private fun switchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(label(title), LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(Switch(ctx).apply {
            isChecked = on
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
        menuBody.addView(row, LayoutParams(MATCH_PARENT, dp(48)))
    }

    private fun stepperRow(title: String, value: () -> String, onStep: (Int) -> Unit) {
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(label(title), LayoutParams(0, WRAP_CONTENT, 1f))
        val v = TextView(ctx).apply {
            text = value(); textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }
        row.addView(smallBtn("－") { onStep(-1); v.text = value() })
        row.addView(v, LayoutParams(dp(76), WRAP_CONTENT))
        row.addView(smallBtn("＋") { onStep(1); v.text = value() })
        menuBody.addView(row, LayoutParams(MATCH_PARENT, dp(52)))
    }

    /** タップで文字入力。確定（キーボードの完了／「確定」）で save を呼び、false なら赤字で知らせる */
    private fun textRow(title: String, value: String, type: Int, swatch: Boolean = false, save: (String) -> Boolean) {
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(label(title), LayoutParams(0, WRAP_CONTENT, 1f))
        val sw = View(ctx)
        fun paintSwatch(s: String) {
            val c = Prefs.parseColor(s)
            sw.background = rounded(c ?: Color.TRANSPARENT, 4).apply { setStroke(dp(1), Color.WHITE) }
        }
        if (swatch) {
            paintSwatch(value)
            row.addView(sw, LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(6) })
        }
        val et = EditText(ctx).apply {
            setText(value)
            inputType = type
            isSingleLine = true
            textSize = 15f
            setTextColor(Color.WHITE)
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            background = rounded(Color.rgb(60, 64, 80), 8)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isFocusableInTouchMode = false
        }
        val ok = smallBtn("確定", Color.rgb(40, 120, 220)) {}
        ok.visibility = GONE
        fun commit() {
            if (save(et.text.toString())) {
                et.setTextColor(Color.WHITE)
                ok.visibility = GONE
                endEditing()
                if (swatch) paintSwatch(et.text.toString())
            } else {
                et.setTextColor(Color.rgb(255, 110, 110))
            }
        }
        et.setOnClickListener {
            if (editing !== et) {
                ok.visibility = VISIBLE
                startEditing(et)
            }
        }
        et.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { commit(); true } else false
        }
        ok.setOnClickListener { commit() }
        row.addView(et, LayoutParams(dp(150), WRAP_CONTENT))
        row.addView(ok)
        menuBody.addView(row, LayoutParams(MATCH_PARENT, dp(52)))
    }

    private fun smallBtn(t: String, color: Int = Color.rgb(60, 64, 80), onClick: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = rounded(color, 8)
        setOnClickListener { onClick() }
        layoutParams = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(4) }
    }

    private fun wideBtn(t: String, color: Int, onClick: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(0, dp(10), 0, dp(10))
        background = rounded(color, 10)
        setOnClickListener { onClick() }
    }

    private fun rounded(color: Int, r: Int) = GradientDrawable().apply { cornerRadius = dp(r).toFloat(); setColor(color) }

    private fun panelBg() = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(Color.argb(245, 28, 30, 40))
        setStroke(dp(1), Color.argb(90, 255, 255, 255))
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    /** ☰ ボタン（丸い背景に三本線。開いている間は白く反転） */
    private class MenuIcon(context: Context) : View(context) {
        var inverted = false
            set(v) { field = v; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val r = minOf(w, h) / 2
            p.style = Paint.Style.FILL
            p.color = if (inverted) Color.argb(240, 255, 255, 255) else Color.argb(225, 40, 44, 56)
            canvas.drawCircle(w / 2, h / 2, r - 2, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = Color.argb(235, 255, 255, 255)
            canvas.drawCircle(w / 2, h / 2, r - 2, p)
            p.style = Paint.Style.FILL
            p.color = if (inverted) Color.rgb(40, 44, 56) else Color.WHITE
            val lw = r * 0.95f; val lh = r * 0.14f
            for (dy in listOf(-0.36f, 0f, 0.36f)) {
                val cy = h / 2 + dy * r
                canvas.drawRoundRect(w / 2 - lw / 2, cy - lh / 2, w / 2 + lw / 2, cy + lh / 2, lh / 2, lh / 2, p)
            }
        }
    }

    /** 画面の高さの 85% を上限にスクロールするメニュー */
    private class MaxHeightScroll(context: Context) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val max = (resources.displayMetrics.heightPixels * 0.85f).toInt()
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
        }
    }
}
