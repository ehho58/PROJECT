package com.example.bitenotifier

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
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
    private lateinit var swatch: View
    private val handler = Handler(Looper.getMainLooper())

    private val liveUpdater = object : Runnable {
        override fun run() {
            val r = Live.ratioPercent
            val th = Prefs.int(this@MainActivity, Prefs.KEY_THRESHOLD) / 10f
            live.text = buildString {
                append("状態: ${Live.message}\n")
                append("一致割合: ")
                append(if (r < 0) "—" else "%.1f%%".format(r))
                append("（しきい値 %.1f%%）".format(th))
            }
            live.setBackgroundColor(if (Live.detected) Color.argb(80, 255, 0, 0) else Color.TRANSPARENT)
            handler.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs.of(this)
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
            text = "アタリ通知を有効にする"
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
            text = "通知のテスト（振動・音）"
            setOnClickListener { BiteNotifierService.instance?.testAlert() }
        })

        // --- 色
        root.addView(label("監視する色（アタリのときだけ出る色）"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        swatch = View(this)
        val colorField = EditText(this).apply {
            hint = Prefs.DEFAULT_COLOR
            setText(Prefs.colorString(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val str = s.toString().trim()
                    val c = Prefs.parseColor(str)
                    error = if (c == null) "カラーコードを解釈できません" else null
                    if (c != null) prefs.edit().putString(Prefs.KEY_COLOR, str).apply()
                    updateSwatch(c)
                }
            })
        }
        row.addView(swatch, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
        row.addView(colorField, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        root.addView(row)
        updateSwatch(Prefs.parseColor(Prefs.colorString(this)))

        slider(root, Prefs.KEY_TOLERANCE, 0, 150) { "色の許容範囲: $it（RGB の距離）" }
        slider(root, Prefs.KEY_THRESHOLD, 1, 300) { "しきい値: %.1f%%（領域内で一致した画素の割合）".format(it / 10f) }

        // --- 領域
        root.addView(label("監視領域（画面に対する %。枠を表示して位置を合わせてください）"))
        slider(root, Prefs.KEY_LEFT, 0, 99) { "左: $it%" }
        slider(root, Prefs.KEY_TOP, 0, 99) { "上: $it%" }
        slider(root, Prefs.KEY_RIGHT, 1, 100) { "右: $it%" }
        slider(root, Prefs.KEY_BOTTOM, 1, 100) { "下: $it%" }
        slider(root, Prefs.KEY_INTERVAL, 50, 1000) { "監視間隔: ${it}ms" }

        check(root, Prefs.KEY_FRAME, "監視領域に枠を表示する（検出中は赤く光る）")
        check(root, Prefs.KEY_VIBRATE, "振動で知らせる")
        check(root, Prefs.KEY_SOUND, "音で知らせる（メディア音量）")

        // --- 自動タップ
        root.addView(label("自動タップ"))
        check(root, Prefs.KEY_AUTO_TAP, "検出時（枠が赤くなったとき）に監視領域の中心を自動でタップする", def = false)
        slider(root, Prefs.KEY_TAP_DELAY, 0, 2000) { "タップまでの待ち時間: ${it}ms" }
        slider(root, Prefs.KEY_TAP_JITTER, 0, 1000) { "ランダムなずれ: 0〜${it}ms（毎回この範囲でタイミングをずらす）" }

        root.addView(TextView(this).apply {
            setPadding(0, dp(16), 0, 0)
            text = "合わせ方:\n" +
                "1. スイッチをオンにし、ゲームを開いて黄色い枠がボタンに重なるよう領域を調整\n" +
                "2. アタリのときと待機中のときの「一致割合」を見比べ、その間にしきい値を設定\n" +
                "（設定画面とゲームを分割画面で並べると調整しやすいです）"
        })

        setContentView(ScrollView(this).apply { addView(root, MATCH_PARENT, WRAP_CONTENT) })
    }

    override fun onResume() {
        super.onResume()
        val enabled = isServiceEnabled()
        status.text = if (enabled) "✅ ユーザー補助サービス: 有効" else
            "⚠️ ユーザー補助サービスが無効です。下のボタンから「アタリ通知」を有効にしてください。"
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

    private fun check(root: LinearLayout, key: String, text: String, def: Boolean = true) {
        root.addView(CheckBox(this).apply {
            this.text = text
            isChecked = Prefs.bool(this@MainActivity, key, def)
            setOnCheckedChangeListener { _, v -> Prefs.of(this@MainActivity).edit().putBoolean(key, v).apply() }
        })
    }

    private fun updateSwatch(c: Int?) {
        swatch.background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setColor(c ?: Color.TRANSPARENT)
            setStroke(dp(1), Color.GRAY)
        }
    }

    private fun showEnableGuide() {
        AlertDialog.Builder(this)
            .setTitle("ユーザー補助サービスを有効にしてください")
            .setMessage(
                "1. 次の画面で「インストール済みのアプリ」（または「ダウンロードしたアプリ」）を開く\n" +
                    "2. 「アタリ通知」をオンにする\n\n" +
                    "オンにできない場合:\n設定 → アプリ → アタリ通知 → 右上の︙ →「制限付き設定を許可」"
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
        val me = ComponentName(this, BiteNotifierService::class.java)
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
