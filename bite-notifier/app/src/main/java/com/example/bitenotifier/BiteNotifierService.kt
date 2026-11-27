package com.example.bitenotifier

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * 画面の指定領域を定期的にキャプチャし、指定色の画素の割合がしきい値を超えた瞬間に
 * 振動・音・枠の点滅で知らせる。「自動タップ」をオンにした場合だけ、検出した瞬間に
 * 監視領域の中心を 1 回タップする。
 */
class BiteNotifierService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var frame: FrameView? = null
    private var running = false
    private var capturing = false
    private var lastDetected = false
    private var lastAlertAt = 0L
    private var tone: ToneGenerator? = null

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
        when (key) {
            Prefs.KEY_ACTIVE -> if (Prefs.isActive(this)) start() else stop()
            Prefs.KEY_FRAME -> updateFrameVisibility()
        }
    }

    // ---------------------------------------------------------------- start / stop

    private fun start() {
        if (running) return
        running = true
        lastDetected = false
        Live.message = "監視中"
        updateFrameVisibility()
        handler.post(loop)
    }

    private fun stop() {
        running = false
        handler.removeCallbacks(loop)
        handler.removeCallbacks(tapRunnable)
        removeFrame()
        tone?.release()
        tone = null
        Live.ratioPercent = -1f
        Live.detected = false
        Live.message = "停止中"
    }

    private fun updateFrameVisibility() {
        if (running && Prefs.bool(this, Prefs.KEY_FRAME, true)) addFrame() else removeFrame()
    }

    private fun addFrame() {
        if (frame != null) return
        val v = FrameView(this)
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
            title = "BiteNotifierFrame"
        }
        windowManager?.addView(v, lp)
        frame = v
    }

    private fun removeFrame() {
        frame?.let { windowManager?.removeViewImmediate(it) }
        frame = null
    }

    // ---------------------------------------------------------------- monitoring

    /** 設定値（%）から画面座標の監視領域を求める。回転にも追従。 */
    private fun regionOnScreen(): Rect {
        val b = windowManager!!.maximumWindowMetrics.bounds
        val l = Prefs.int(this, Prefs.KEY_LEFT)
        val t = Prefs.int(this, Prefs.KEY_TOP)
        val r = max(l + 1, Prefs.int(this, Prefs.KEY_RIGHT))
        val btm = max(t + 1, Prefs.int(this, Prefs.KEY_BOTTOM))
        return Rect(
            b.left + b.width() * l / 100, b.top + b.height() * t / 100,
            b.left + b.width() * r / 100, b.top + b.height() * btm / 100,
        )
    }

    private fun scheduleNext() {
        if (running) handler.postDelayed(loop, Prefs.int(this, Prefs.KEY_INTERVAL).toLong())
    }

    private fun tick() {
        if (!running || capturing) return
        if (!getSystemService(PowerManager::class.java).isInteractive) {
            handler.postDelayed(loop, 1000)
            return
        }
        val region = regionOnScreen()
        frame?.region = RectF(region)

        // 監視領域の中心を含むアプリのウィンドウ（いちばん手前のもの）を撮る
        val cx = region.centerX()
        val cy = region.centerY()
        val bounds = Rect()
        val target = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstOrNull { it.getBoundsInScreen(bounds); bounds.contains(cx, cy) }

        if (target == null) {
            Live.message = "監視領域にアプリの画面がありません"
            scheduleNext()
            return
        }
        target.getBoundsInScreen(bounds)
        val winLeft = bounds.left
        val winTop = bounds.top

        capturing = true
        takeScreenshotOfWindow(target.id, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                capturing = false
                val buffer = result.hardwareBuffer
                val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                buffer.close()
                if (hw != null && running) {
                    val local = Rect(region).apply { offset(-winLeft, -winTop) }
                    if (local.intersect(0, 0, hw.width, hw.height)) {
                        evaluate(measure(hw, local))
                    }
                }
                scheduleNext()
            }

            override fun onFailure(errorCode: Int) {
                capturing = false
                Live.message = if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW)
                    "このアプリは画面保護されているため読み取れません"
                else "キャプチャ失敗 (code $errorCode)"
                scheduleNext()
            }
        })
    }

    /** 領域内で指定色に近い画素の割合（%）を返す。 */
    private fun measure(hw: Bitmap, r: Rect): Float {
        // ハードウェアビットマップは直接読めないので、領域だけ切り出してから CPU 側にコピー
        val crop = Bitmap.createBitmap(hw, r.left, r.top, r.width(), r.height())
        val sw = if (crop.config == Bitmap.Config.HARDWARE) crop.copy(Bitmap.Config.ARGB_8888, false) else crop
        val w = sw.width
        val h = sw.height
        val px = IntArray(w * h)
        sw.getPixels(px, 0, w, 0, 0, w, h)

        val target = Prefs.color(this)
        val tr = Color.red(target)
        val tg = Color.green(target)
        val tb = Color.blue(target)
        val tol = Prefs.int(this, Prefs.KEY_TOLERANCE)
        val tol2 = tol * tol
        var hit = 0
        for (c in px) {
            val dr = Color.red(c) - tr
            val dg = Color.green(c) - tg
            val db = Color.blue(c) - tb
            if (dr * dr + dg * dg + db * db <= tol2) hit++
        }
        return if (px.isEmpty()) 0f else hit * 100f / px.size
    }

    private fun evaluate(ratio: Float) {
        val threshold = Prefs.int(this, Prefs.KEY_THRESHOLD) / 10f
        val detected = ratio >= threshold
        Live.ratioPercent = ratio
        Live.detected = detected
        Live.message = if (detected) "アタリ検出！" else "監視中"
        frame?.alert = detected

        val now = SystemClock.uptimeMillis()
        if (detected && !lastDetected && now - lastAlertAt > 1000) {
            lastAlertAt = now
            alert()
            if (Prefs.bool(this, Prefs.KEY_AUTO_TAP, false)) scheduleTap()
        }
        lastDetected = detected
    }

    private fun alert() {
        if (Prefs.bool(this, Prefs.KEY_VIBRATE, true)) {
            getSystemService(VibratorManager::class.java).defaultVibrator
                .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 80, 180), -1))
        }
        if (Prefs.bool(this, Prefs.KEY_SOUND, true)) {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 90).also { tone = it }
            t.startTone(ToneGenerator.TONE_PROP_BEEP2, 250)
        }
    }

    // ---------------------------------------------------------------- auto tap

    private var tapX = 0f
    private var tapY = 0f
    private val tapRunnable = Runnable { if (running) tap(tapX, tapY) }

    /** 検出した瞬間の監視領域の中心を、設定した待ち時間＋ランダムなずれ（0〜上限）のあとにタップする。 */
    private fun scheduleTap() {
        val r = regionOnScreen()
        tapX = r.exactCenterX()
        tapY = r.exactCenterY()
        handler.removeCallbacks(tapRunnable)
        val jitter = Prefs.int(this, Prefs.KEY_TAP_JITTER)
        val delay = Prefs.int(this, Prefs.KEY_TAP_DELAY) + if (jitter > 0) Random.nextInt(jitter + 1) else 0
        handler.postDelayed(tapRunnable, delay.toLong())
    }

    private fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { Live.message = "自動タップしました" }
            override fun onCancelled(g: GestureDescription?) { Live.message = "自動タップがキャンセルされました" }
        }, null)
        if (!ok) Live.message = "自動タップできません（ユーザー補助を一度オフ→オンにしてください）"
    }

    /** 設定画面の「テスト」ボタン用 */
    fun testAlert() = alert()

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        @Volatile var instance: BiteNotifierService? = null
    }
}
