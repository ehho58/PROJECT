package com.example.gatherguide

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var live: TextView
    private lateinit var activeSwitch: Switch
    private val handler = Handler(Looper.getMainLooper())

    private val liveUpdater = object : Runnable {
        override fun run() {
            val base = Prefs.modeName(this@MainActivity)
            val mode = if (Prefs.isRepair(this@MainActivity))
                "$base（修理の割り込み中 手順 ${Prefs.repairStep(this@MainActivity).label}）" else base
            live.text = "モード: $mode\n現在: ${Live.step}" + if (Live.detail.isNotEmpty()) "\n${Live.detail}" else ""
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        status = TextView(this).apply { textSize = 15f }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "ユーザー補助の設定を開く"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })

        activeSwitch = Switch(this).apply {
            text = "採取・修理ガイドを有効にする"
            textSize = 17f
            setPadding(0, dp(12), 0, dp(12))
            setOnCheckedChangeListener { b, checked ->
                if (checked && !isServiceEnabled()) {
                    b.isChecked = false
                    showEnableGuide()
                } else {
                    Prefs.setActive(this@MainActivity, checked)
                }
            }
        }
        root.addView(activeSwitch)

        live = TextView(this).apply {
            textSize = 16f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        root.addView(live)
        root.addView(Button(this).apply {
            text = "修理を開始／終了する"
            setOnClickListener { Prefs.setRepair(this@MainActivity, !Prefs.isRepair(this@MainActivity)) }
        })
        // 読み取りに失敗して先に進めないとき用に、修理の手順を手動で 1 つずつ動かす
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(Button(this@MainActivity).apply {
                text = "◀ 修理の前の手順へ"
                setOnClickListener { Prefs.repairStep(this@MainActivity).prev?.let { Prefs.setRepairStep(this@MainActivity, it) } }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(Button(this@MainActivity).apply {
                text = "修理の次の手順へ ▶"
                setOnClickListener { Prefs.repairStep(this@MainActivity).next?.let { Prefs.setRepairStep(this@MainActivity, it) } }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })

        root.addView(label("探すアイテム名（一覧の表記と同じ文字。一部だけでも可）"))
        root.addView(EditText(this).apply {
            hint = Prefs.DEFAULT_TARGET
            setText(Prefs.target(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    Prefs.of(this@MainActivity).edit().putString(Prefs.KEY_TARGET, s.toString().trim()).apply()
                }
            })
        })

        slider(root, Prefs.KEY_WAIT, 1, 60) { "方位磁石になってからバッグを光らせるまで: ${it}秒" }
        slider(root, Prefs.KEY_INTERVAL, 200, 2000) { "監視間隔: ${it}ms" }

        root.addView(label("自動タップ"))
        check(root, Prefs.KEY_AUTO_TAP, "赤枠が出たら自動でタップする", false)
        slider(root, Prefs.KEY_TAP_WAIT, 1000, 5000) { "タップまでの待ち時間: ${it}ms（最低 1 秒）" }
        slider(root, Prefs.KEY_TAP_JITTER, 0, 3000) { "ランダムなずれ: 0〜${it}ms（毎回この範囲でずらす）" }
        slider(root, Prefs.KEY_FISH_TAP_WAIT, 0, 1000) { "釣り: アタリからタップまでの待ち時間: ${it}ms" }
        slider(root, Prefs.KEY_FISH_TAP_JITTER, 0, 1000) { "釣り: ランダムなずれ: 0〜${it}ms" }
        slider(root, Prefs.KEY_FWD_HOLD, 300, 3000) { "釣り: 黄色の枠のとき前に進む時間（画面中央を上に押し続ける）: ${it}ms" }

        root.addView(label("ボタンの位置（通常は変更不要。ずれている場合のみ調整）"))
        check(root, Prefs.KEY_SHOW_AREAS, "判定位置を表示する（方位磁石を検出すると緑になる）", false)
        slider(root, Prefs.KEY_ACT_X, 500, 1000) { "右下ボタン 横: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_ACT_Y, 500, 1000) { "右下ボタン 縦: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_ACT_R, 10, 80) { "右下ボタン 大きさ: $it" }
        slider(root, Prefs.KEY_BAG_X, 500, 1000) { "バッグ 横: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_BAG_Y, 500, 1000) { "バッグ 縦: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_BAG_R, 10, 80) { "バッグ 大きさ: $it" }

        root.addView(TextView(this).apply {
            setPadding(0, dp(16), 0, 0)
            text = "画面上部：モード表示をタップでモードの一覧（ガイドOFF／採取／釣り）、☰ でメニュー\n" +
                "ガイドをオンにすると「ガイドOFF」（何もしない）から始まります\n" +
                "修理は道具が壊れると自動で割り込み、⑬で元のモードに戻ります（メニューから手動でも開始・終了可）\n" +
                "釣りモード：右下ボタンの色でアタリを検出し、振動・音・赤枠で知らせます（設定はメニューから）\n\n" +
                "【採取モード】\n" +
                "① 右下が方位磁石のまま設定秒数たつ → バッグ\n" +
                "② バッグ画面 → 右下の「アイテム」タブ\n" +
                "③ アイテムタブ選択中 → 設定したアイテム\n" +
                "④ アイテムの詳細 →「入手方法」\n" +
                "⑤ 入手方法の一覧 → いちばん上の行\n" +
                "⑥ 移動・採集中 → 方位磁石に戻ったら①へ\n" +
                "狩り場の入場: 入場ボタンにコイン数あり → 左上の選択済み／なし → 入場\n" +
                "　「入場しますか？」→ 緑の入場\n\n" +
                "【修理モード】「クエストに必要なアイテムがありません」で①から開始。必ず順番どおりに進む\n" +
                "① キャンセル　①-1 詳細の×　①-2 バッグの×\n" +
                "② ミニマップ　③ 家のマーク　④ 即時移動\n" +
                "⑤ マイホームでバッグ　⑥ 下から3つめの装備枠　⑦ 刻印強化しに行く　⑦-1 退出\n" +
                "⑦-2（出たときだけ）スキップ\n" +
                "⑧ 修理　⑨ 会話を進める　⑩ 全部修理　⑪ 修理\n" +
                "⑫ 修理完了（真ん中）　⑫-1（出たときだけ）会話終了\n" +
                "⑫-2（出たときだけ）会話の続き（真ん中）\n" +
                "⑬ 方位磁石の画面に戻る → 採取モードに戻る\n\n" +
                "※ 画面の読み取りと枠の表示だけを行い、ゲームへのタップはしません"
        })

        setContentView(ScrollView(this).apply { addView(root, MATCH_PARENT, WRAP_CONTENT) })
    }

    override fun onResume() {
        super.onResume()
        val enabled = isServiceEnabled()
        status.text = if (enabled) "✅ ユーザー補助サービス: 有効" else
            "⚠️ ユーザー補助サービスが無効です。下のボタンから「採取・修理ガイド」を有効にしてください。"
        activeSwitch.isChecked = enabled && Prefs.isActive(this)
        handler.post(liveUpdater)
    }

    override fun onPause() {
        handler.removeCallbacks(liveUpdater)
        super.onPause()
    }

    private fun slider(root: LinearLayout, key: String, min: Int, max: Int, text: (Int) -> String) {
        val lbl = label("")
        root.addView(lbl)
        root.addView(SeekBar(this).apply {
            this.max = max - min
            progress = (Prefs.int(this@MainActivity, key) - min).coerceIn(0, max - min)
            lbl.text = text(progress + min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    lbl.text = text(v + min)
                    if (fromUser) Prefs.of(this@MainActivity).edit().putInt(key, v + min).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
    }

    private fun check(root: LinearLayout, key: String, text: String, def: Boolean) {
        root.addView(CheckBox(this).apply {
            this.text = text
            isChecked = Prefs.bool(this@MainActivity, key, def)
            setOnCheckedChangeListener { _, v -> Prefs.of(this@MainActivity).edit().putBoolean(key, v).apply() }
        })
    }

    private fun showEnableGuide() {
        AlertDialog.Builder(this)
            .setTitle("ユーザー補助サービスを有効にしてください")
            .setMessage(
                "1. 次の画面で「インストール済みのアプリ」（または「ダウンロードしたアプリ」）を開く\n" +
                    "2. 「採取・修理ガイド」をオンにする\n\n" +
                    "オンにできない場合:\n設定 → アプリ → 採取・修理ガイド → 右上の︙ →「制限付き設定を許可」"
            )
            .setPositiveButton("ユーザー補助の設定を開く") { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNeutralButton("アプリ情報を開く") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun isServiceEnabled(): Boolean {
        val am = getSystemService(AccessibilityManager::class.java)
        if (am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == packageName }
        ) return true
        val me = ComponentName(this, GuideService::class.java)
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        setPadding(0, dp(12), 0, dp(2))
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()
}
