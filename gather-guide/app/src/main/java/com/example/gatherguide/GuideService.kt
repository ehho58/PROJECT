package com.example.gatherguide

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlin.random.Random

/**
 * 採取の手順をガイドする。画面を定期的に読み取り、次に押す場所に赤枠を表示する。
 * 「自動タップ」がオンなら、赤枠が出てから「待ち時間（既定 1 秒）＋ランダムなずれ（0〜既定 3 秒）」
 * のあとに赤枠の中心をタップする。
 *
 *  ⑥/① フィールド: 右下ボタンを色で判定。方位磁石が N 秒続いたらバッグボタンを光らせる
 *  ②〜⑤ バッグ以降: 文字認識で画面を判定し、該当箇所を光らせる
 */
class GuideService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var view: HighlightView? = null
    private var running = false
    private var busy = false
    private var compassSince = 0L
    /** 方位磁石の判定が連続で外れた回数（一瞬の誤判定でカウントをやり直さないため） */
    private var compassMiss = 0
    private val recognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    private val loop = Runnable { tick() }

    override fun onServiceConnected() {
        windowManager = getSystemService(WindowManager::class.java)
        Prefs.of(this).registerOnSharedPreferenceChangeListener(this)
        if (Prefs.isActive(this)) start()
    }

    override fun onDestroy() {
        stop()
        Prefs.of(this).unregisterOnSharedPreferenceChangeListener(this)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        if (key == Prefs.KEY_ACTIVE) if (Prefs.isActive(this)) start() else stop()
    }

    private fun start() {
        if (running) return
        running = true
        compassSince = 0
        val v = HighlightView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            title = "GatherGuideOverlay"
        }
        windowManager?.addView(v, lp)
        view = v
        Live.step = "開始"
        handler.post(loop)
    }

    private fun stop() {
        running = false
        handler.removeCallbacks(loop)
        cancelTap()
        view?.let { windowManager?.removeViewImmediate(it) }
        view = null
        Live.step = "停止中"
        Live.detail = ""
    }

    private fun scheduleNext() {
        busy = false
        if (running) handler.postDelayed(loop, Prefs.int(this, Prefs.KEY_INTERVAL).toLong())
    }

    /** 設定（‰）から画面座標の円（外接矩形）を求める */
    private fun circle(screen: Rect, kx: String, ky: String, kr: String): RectF {
        val cx = screen.left + screen.width() * Prefs.int(this, kx) / 1000f
        val cy = screen.top + screen.height() * Prefs.int(this, ky) / 1000f
        val r = screen.width() * Prefs.int(this, kr) / 1000f
        return RectF(cx - r, cy - r, cx + r, cy + r)
    }

    private fun tick() {
        if (!running || busy) return
        if (!getSystemService(PowerManager::class.java).isInteractive) {
            handler.postDelayed(loop, 1000)
            return
        }
        // いちばん手前の全画面に近いアプリのウィンドウ（＝ゲーム）を撮る
        val screen = windowManager!!.maximumWindowMetrics.bounds
        val b = Rect()
        val win = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstOrNull { it.getBoundsInScreen(b); b.width() * b.height() >= screen.width() * screen.height() / 2 }
        if (win == null) {
            show("待機中", "全画面のアプリがありません", emptyList(), screen)
            handler.postDelayed(loop, 1000)
            return
        }
        win.getBoundsInScreen(b)
        val winLeft = b.left
        val winTop = b.top

        busy = true
        takeScreenshotOfWindow(win.id, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val buffer = result.hardwareBuffer
                val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                buffer.close()
                if (hw == null || !running) { scheduleNext(); return }
                analyze(hw, screen, winLeft, winTop)
            }

            override fun onFailure(errorCode: Int) {
                show("読み取れません", if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW)
                    "このアプリは画面保護されています" else "キャプチャ失敗 (code $errorCode)", emptyList(), screen)
                scheduleNext()
            }
        })
    }

    private fun analyze(hw: Bitmap, screen: Rect, winLeft: Int, winTop: Int) {
        val act = circle(screen, Prefs.KEY_ACT_X, Prefs.KEY_ACT_Y, Prefs.KEY_ACT_R)
        val bag = circle(screen, Prefs.KEY_BAG_X, Prefs.KEY_BAG_Y, Prefs.KEY_BAG_R)

        // ---- 右下ボタンの状態（色で判定。ここは軽い処理）
        val local = Rect(act.left.toInt() - winLeft, act.top.toInt() - winTop,
            act.right.toInt() - winLeft, act.bottom.toInt() - winTop)
        val button = if (local.intersect(0, 0, hw.width, hw.height)) {
            val crop = Bitmap.createBitmap(hw, local.left, local.top, local.width(), local.height())
            val sw = if (crop.config == Bitmap.Config.HARDWARE) crop.copy(Bitmap.Config.ARGB_8888, false) else crop
            val px = IntArray(sw.width * sw.height)
            sw.getPixels(px, 0, sw.width, 0, 0, sw.width, sw.height)
            Analyzer.classifyButton(px, sw.width, sw.height)
        } else Analyzer.Button.OTHER

        val circles = if (Prefs.bool(this, Prefs.KEY_SHOW_AREAS, false))
            listOf(act to (button == Analyzer.Button.COMPASS), bag to false) else emptyList()

        when (button) {
            Analyzer.Button.MOVING -> {
                compassSince = 0
                show("⑥ 移動・採集中", "方位磁石に戻るのを待っています", emptyList(), screen, circles)
                scheduleNext()
            }
            Analyzer.Button.COMPASS -> {
                compassMiss = 0
                val now = SystemClock.uptimeMillis()
                if (compassSince == 0L) compassSince = now
                val waitMs = Prefs.int(this, Prefs.KEY_WAIT) * 1000L
                val elapsed = now - compassSince
                if (elapsed >= waitMs) {
                    show("① バッグを開く", "", listOf(bag), screen, circles)
                } else {
                    show("① 方位磁石を検出", "あと %.0f 秒でバッグを表示".format((waitMs - elapsed) / 1000f),
                        emptyList(), screen, circles)
                }
                scheduleNext()
            }
            Analyzer.Button.OTHER -> {
                if (++compassMiss >= 3) compassSince = 0
                // ---- 文字認識（②〜⑤）
                val full = hw.copy(Bitmap.Config.ARGB_8888, false)
                recognizer.process(InputImage.fromBitmap(full, 0))
                    .addOnSuccessListener { text ->
                        if (running) {
                            val r = Analyzer.analyzeText(text, full, Prefs.target(this))
                            val rects = r.rects.map { RectF(it).apply { offset(winLeft.toFloat(), winTop.toFloat()) } }
                            show(r.step, r.detail, rects, screen, circles)
                        }
                        scheduleNext()
                    }
                    .addOnFailureListener { e ->
                        show("文字認識エラー", e.message ?: "", emptyList(), screen, circles)
                        scheduleNext()
                    }
            }
        }
    }

    private fun show(
        step: String, detail: String, rects: List<RectF>, screen: Rect,
        circles: List<Pair<RectF, Boolean>> = emptyList(),
    ) {
        Live.step = step
        Live.detail = detail
        view?.show(rects, circles)
        updateAutoTap(step, rects)
    }

    // ---------------------------------------------------------------- auto tap

    private var tapStep: String? = null   // タップを予約している手順
    private var tapRect: RectF? = null    // 最新の赤枠（タップ時はこの中心を押す）
    private val tapRunnable = Runnable { fireTap() }

    /** 赤枠が出たらタップを予約し、赤枠が消えたら取り消す。 */
    private fun updateAutoTap(step: String, rects: List<RectF>) {
        if (!running || rects.isEmpty() || !Prefs.bool(this, Prefs.KEY_AUTO_TAP, false)) {
            cancelTap()
            return
        }
        tapRect = rects[0]
        if (tapStep != step) {
            tapStep = step
            scheduleTap()
        }
    }

    private fun scheduleTap() {
        handler.removeCallbacks(tapRunnable)
        val jitter = Prefs.int(this, Prefs.KEY_TAP_JITTER)
        val delay = Prefs.int(this, Prefs.KEY_TAP_WAIT) + if (jitter > 0) Random.nextInt(jitter + 1) else 0
        handler.postDelayed(tapRunnable, delay.toLong())
    }

    private fun cancelTap() {
        handler.removeCallbacks(tapRunnable)
        tapStep = null
        tapRect = null
    }

    private fun fireTap() {
        val r = tapRect ?: return
        if (!running) return
        val path = Path().apply { moveTo(r.centerX(), r.centerY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        if (!dispatchGesture(gesture, null, null)) {
            Live.detail = "自動タップできません（ユーザー補助を一度オフ→オンにしてください）"
        }
        // 同じ赤枠が出たままなら（タップが効かなかったら）、また待ち時間をおいて押し直す
        scheduleTap()
    }
}
