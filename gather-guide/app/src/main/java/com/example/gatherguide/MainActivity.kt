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
            live.text = "現在: ${Live.step}" + if (Live.detail.isNotEmpty()) "\n${Live.detail}" else ""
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
            text = "採取ガイドを有効にする"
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

        root.addView(label("ボタンの位置（通常は変更不要。ずれている場合のみ調整）"))
        root.addView(label("自動タップ"))
        check(root, Prefs.KEY_AUTO_TAP, "赤枠が出たら自動でタップする", false)
        slider(root, Prefs.KEY_TAP_WAIT, 1000, 5000) { "タップまでの待ち時間: ${it}ms（最低 1 秒）" }
        slider(root, Prefs.KEY_TAP_JITTER, 0, 3000) { "ランダムなずれ: 0〜${it}ms（毎回この範囲でずらす）" }

        check(root, Prefs.KEY_SHOW_AREAS, "判定位置を表示する（方位磁石を検出すると緑になる）", false)
        slider(root, Prefs.KEY_ACT_X, 500, 1000) { "右下ボタン 横: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_ACT_Y, 500, 1000) { "右下ボタン 縦: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_ACT_R, 10, 80) { "右下ボタン 大きさ: $it" }
        slider(root, Prefs.KEY_BAG_X, 500, 1000) { "バッグ 横: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_BAG_Y, 500, 1000) { "バッグ 縦: %.1f%%".format(it / 10f) }
        slider(root, Prefs.KEY_BAG_R, 10, 80) { "バッグ 大きさ: $it" }

        root.addView(TextView(this).apply {
            setPadding(0, dp(16), 0, 0)
            text = "手順:\n" +
                "① 右下が方位磁石のまま設定秒数たつ → バッグ\n" +
                "② バッグ画面 → 右下の「アイテム」タブ\n" +
                "③ アイテムタブ選択中 → 設定したアイテム\n" +
                "④ アイテムの詳細 →「入手方法」\n" +
                "⑤ 入手方法の一覧 → いちばん上の行\n" +
                "⑥ 移動・採集中 → 方位磁石に戻ったら①へ\n\n" +
                "※ 画面の読み取りと枠の表示だけを行い、タップはしません"
        })

        setContentView(ScrollView(this).apply { addView(root, MATCH_PARENT, WRAP_CONTENT) })
    }

    override fun onResume() {
        super.onResume()
        val enabled = isServiceEnabled()
        status.text = if (enabled) "✅ ユーザー補助サービス: 有効" else
            "⚠️ ユーザー補助サービスが無効です。下のボタンから「採取ガイド」を有効にしてください。"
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
                    "2. 「採取ガイド」をオンにする\n\n" +
                    "オンにできない場合:\n設定 → アプリ → 採取ガイド → 右上の︙ →「制限付き設定を許可」"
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
