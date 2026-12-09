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
 * のあとに赤枠の中心をタップする（採取・修理）。釣りのアタリは既定で 0〜1 秒のあいだに 1 回だけタップする。
 * メニューを開いている間はタップしない。
 *
 *  ⑥/① フィールド: 右下ボタンを色で判定。方位磁石が N 秒続いたらバッグボタンを光らせる
 *  ②〜⑤ バッグ以降: 文字認識で画面を判定し、該当箇所を光らせる
 */
class GuideService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var view: HighlightView? = null
    private var panel: TopPanel? = null
    private var panelParams: WindowManager.LayoutParams? = null
    /** メニュー・モード一覧を開いている間は赤枠を隠す */
    private var menuOpen = false

    // 釣り（アタリ通知）
    private var fishLast = false
    private var fishAlertAt = 0L
    private var tone: android.media.ToneGenerator? = null

    // クエスト：ゴールド収集
    private var goldChoice: Analyzer.GoldChoice? = null
    // 釣りモード改: ⑤「釣り場に移動」を光らせたか（その画面が消えたら⑥の釣りへ）
    private var fishk5Shown = false
    private var lootSince = 0L
    /** sticky な手順で、読み取りが途切れたときに出し続ける直前の枠 */
    private var lastRepairRects: List<RectF> = emptyList()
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
        when (key) {
            Prefs.KEY_ACTIVE -> if (Prefs.isActive(this)) start() else stop()
            Prefs.KEY_REPAIR, Prefs.KEY_REPAIR_STEP, Prefs.KEY_MODE, Prefs.KEY_GOLD_STEP,
            Prefs.KEY_FISHK_STEP, Prefs.KEY_FISH_SPOT -> {
                fishk5Shown = false
                compassSince = 0
                lastRepairRects = emptyList()
                fishLast = false
                cancelTap() // モードや手順が変わったら予約中の自動タップは取り消す
                cancelForward()
                view?.show(emptyList(), emptyList())
                panel?.refreshBar()
            }
        }
    }

    private fun start() {
        if (running) return
        running = true
        // ガイドをオンにしたときは必ずガイドOFF（何もしない）から始める
        Prefs.setMode(this, Prefs.MODE_OFF)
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

        // 画面中央上部のモード表示と ☰ メニュー（このウィンドウだけはタッチを受け付ける）
        val p = TopPanel(android.view.ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault), object : TopPanel.Host {
            override fun onOpenChanged(open: Boolean) {
                menuOpen = open
                if (open) { cancelTap(); cancelForward() }
                view?.visibility = if (open) android.view.View.INVISIBLE else android.view.View.VISIBLE
            }
            override fun setFocusable(focusable: Boolean) {
                val lp = panelParams ?: return
                lp.flags = if (focusable) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                panel?.let { windowManager?.updateViewLayout(it, lp) }
            }
            override fun openSettings() {
                startActivity(android.content.Intent(this@GuideService, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
        val plp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            y = (resources.displayMetrics.density * 8).toInt()
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            setFitInsetsTypes(0)
            title = "GatherGuideTopPanel"
        }
        windowManager?.addView(p, plp)
        panel = p
        panelParams = plp
        menuOpen = false

        Live.step = "開始"
        handler.post(loop)
    }

    private fun stop() {
        running = false
        handler.removeCallbacks(loop)
        cancelTap()
        cancelForward()
        view?.let { windowManager?.removeViewImmediate(it) }
        view = null
        panel?.let { windowManager?.removeViewImmediate(it) }
        panel = null
        panelParams = null
        tone?.release()
        tone = null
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
        if (Prefs.isOff(this)) {
            // ガイドOFF: 画面のキャプチャもしない（電池を使わない）
            show("ガイドOFF", "モード表示をタップして作業モードを選んでください", emptyList(), Rect())
            handler.postDelayed(loop, 1000)
            return
        }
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
        // 釣りモード（修理の割り込み中でなければ）はアタリの監視だけ行う
        // 釣りモード改は⑥（釣り場に着いたあと）から従来の釣りモードと同じ監視
        val fish2Fishing = Prefs.isFish2(this) && Prefs.fishkStep(this) == Analyzer.FishKStep.K6
        if ((Prefs.isFish(this) || fish2Fishing) && !Prefs.isRepair(this)) {
            fishAnalyze(hw, screen, winLeft, winTop)
            scheduleNext()
            return
        }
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

        if (Prefs.isQuest(this)) {
            questAnalyze(hw, button, act, screen, winLeft, winTop, circles)
            return
        }
        if (Prefs.isFish2(this) && !Prefs.isRepair(this)) {
            fishkAnalyze(hw, button, screen, winLeft, winTop, circles)
            return
        }

        when (button) {
            Analyzer.Button.MOVING -> {
                compassSince = 0
                if (Prefs.isRepair(this)) {
                    val cur = Prefs.repairStep(this)
                    show("修理${cur.label} 移動中", "次は ${cur.next?.label ?: "—"} の画面", emptyList(), screen, circles)
                } else {
                    show("⑥ 移動・採集中", "方位磁石に戻るのを待っています", emptyList(), screen, circles)
                }
                scheduleNext()
            }
            Analyzer.Button.COMPASS -> if (Prefs.isRepair(this)) {
                compassMiss = 0
                compassSince = 0
                // 修理モード: マイホーム（バッグの上に緑のアイコン 2 つ）なら⑤バッグ、それ以外は②ミニマップ
                val w = screen.width().toFloat()
                val h = screen.height().toFloat()
                val r = w * 0.0225f
                fun icon(cx: Float) = RectF(cx - r, h * 0.7984f - r, cx + r, h * 0.7984f + r)
                val atHome = listOf(icon(w * 0.8075f), icon(w * 0.874f)).all { greenRatio(hw, it, winLeft, winTop) >= 0.3f }
                val cands = if (atHome) {
                    mapOf(Analyzer.RepairStep.S5 to listOf(bag))
                } else {
                    val mr = w * 0.057f
                    mapOf(Analyzer.RepairStep.S2 to listOf(RectF(w * 0.9325f - mr, h * 0.1024f - mr, w * 0.9325f + mr, h * 0.1024f + mr)))
                } + (Analyzer.RepairStep.S13 to emptyList()) // ⑬ 方位磁石の画面に戻った
                resolveRepair(cands, screen, circles)
                scheduleNext()
            } else {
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
                            // 採取モード中に「クエストに必要なアイテムがありません」→ 修理モード①から開始
                            if (!Prefs.isRepair(this) && Analyzer.hasBrokenDialog(text)) Prefs.setRepair(this, true)

                            val off = { r: RectF -> RectF(r).apply { offset(winLeft.toFloat(), winTop.toFloat()) } }
                            if (Prefs.isRepair(this)) {
                                val cands = Analyzer.repairCandidates(text, full).mapValues { (step, rects) ->
                                    // ③ 家のマークは文字がないので色で探す
                                    (if (step == Analyzer.RepairStep.S3) listOfNotNull(findHouse(full)) else rects).map(off)
                                }
                                resolveRepair(cands, screen, circles)
                            } else {
                                val r = Analyzer.analyzeText(text, full, Prefs.target(this))
                                show(r.step, r.detail, r.rects.map(off), screen, circles)
                            }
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

    /**
     * 修理モードの手順を順番どおりに進める。
     * いまの画面が「今の手順」か「すぐ次の手順」に当てはまるときだけ枠を出し、次の手順なら 1 つ進める。
     * それ以外（順番に合わない画面）では何も光らせない。⑫に進んだら修理モードを終了する。
     */
    private fun resolveRepair(cands: Map<Analyzer.RepairStep, List<RectF>>, screen: Rect, circles: List<Pair<RectF, Boolean>>) {
        val cur = Prefs.repairStep(this)
        val next = cur.next
        val step = when {
            cur in cands -> cur
            // 次の手順（次が条件付きの手順なら、それを飛ばした先も）の画面なら進める
            else -> cur.nextCandidates.firstOrNull { it in cands }?.also { Prefs.setRepairStep(this, it) }
        }
        if (step == null && cur.sticky && lastRepairRects.isNotEmpty()) {
            // 真ん中を光らせる手順は、次の手順の画面になるまで光らせ続ける
            show("修理${cur.label} ${cur.action}", "", lastRepairRects, screen, circles)
            return
        }
        if (step == null) {
            show("修理${cur.label} 待機中", "次は ${next?.label ?: "—"}（${next?.action ?: ""}）の画面を待っています",
                emptyList(), screen, circles)
            return
        }
        val rects = cands.getValue(step)
        lastRepairRects = rects
        if (step == Analyzer.RepairStep.S13) {
            // ⑬ フィールド（方位磁石）に戻ったので修理の割り込みを終了し、元の作業モードへ
            lastRepairRects = emptyList()
            show("修理⑬ 修理終了", "元のモードに戻りました", emptyList(), screen, circles)
            Prefs.setRepair(this, false)
            return
        }
        show("修理${step.label} ${step.action}", if (rects.isEmpty()) "押す場所を読み取れません" else "", rects, screen, circles)
    }

    /** 釣りモード改の①〜⑤。①（方位磁石の画面）は色、それ以外は文字認識で判定する */
    private fun fishkAnalyze(
        hw: Bitmap, button: Analyzer.Button, screen: Rect, winLeft: Int, winTop: Int,
        circles: List<Pair<RectF, Boolean>>,
    ) {
        if (button == Analyzer.Button.COMPASS) {
            // ① 左上の顔アイコン（顔は変わるので位置で光らせる）
            val w = screen.width().toFloat(); val h = screen.height().toFloat(); val r = w * 0.045f
            val face = RectF(w * 0.04f - r, h * 0.068f - r, w * 0.04f + r, h * 0.068f + r)
            resolveFishK(mapOf(Analyzer.FishKStep.K1 to listOf(face)), false, screen, circles)
            scheduleNext()
            return
        }
        val full = hw.copy(Bitmap.Config.ARGB_8888, false)
        recognizer.process(InputImage.fromBitmap(full, 0))
            .addOnSuccessListener { text ->
                if (running && Prefs.isFish2(this)) {
                    val scan = Analyzer.fishkCandidates(text, full, Prefs.spot(this).name)
                    val cands = scan.cands.mapValues { (_, rs) -> rs.map { RectF(it).apply { offset(winLeft.toFloat(), winTop.toFloat()) } } }
                    resolveFishK(cands, scan.yellow, screen, circles)
                }
                scheduleNext()
            }
            .addOnFailureListener { e ->
                show("文字認識エラー", e.message ?: "", emptyList(), screen, circles)
                scheduleNext()
            }
    }

    /** 釣りモード改の手順を順番どおりに進める。⑤の画面が消えたら⑥（釣りの監視）へ */
    private fun resolveFishK(
        cands: Map<Analyzer.FishKStep, List<RectF>>, yellow: Boolean, screen: Rect, circles: List<Pair<RectF, Boolean>>,
    ) {
        val cur = Prefs.fishkStep(this)
        if (cur == Analyzer.FishKStep.K5 && Analyzer.FishKStep.K5 !in cands && fishk5Shown) {
            Prefs.setFishkStep(this, Analyzer.FishKStep.K6)
            show("釣り改⑥ 釣り場へ移動中", "着いたらアタリを監視します", emptyList(), screen, circles)
            return
        }
        val next = cur.next
        val step = when {
            cur in cands -> cur
            next != null && next != Analyzer.FishKStep.K6 && next in cands -> next.also { Prefs.setFishkStep(this, it) }
            else -> null
        }
        if (step == null) {
            show("釣り改${cur.label} 待機中", "次は ${next?.label ?: "—"}（${next?.action ?: ""}）の画面を待っています",
                emptyList(), screen, circles)
            return
        }
        if (step == Analyzer.FishKStep.K5) fishk5Shown = true
        val rects = cands.getValue(step)
        if (step == Analyzer.FishKStep.K4 && yellow) {
            show("釣り改④ 釣り場を選ぶ", "「${Prefs.spot(this).name}」が見えません。一覧をスクロールしてください",
                emptyList(), screen, circles, yellow = rects)
        } else {
            show("釣り改${step.label} ${step.action}", if (rects.isEmpty()) "押す場所を読み取れません" else "", rects, screen, circles)
        }
    }

    /** クエスト：ゴールド収集。①⑧（方位磁石の画面）は色、それ以外は文字認識で判定する */
    private fun questAnalyze(
        hw: Bitmap, button: Analyzer.Button, act: RectF, screen: Rect, winLeft: Int, winTop: Int,
        circles: List<Pair<RectF, Boolean>>,
    ) {
        if (button == Analyzer.Button.COMPASS) {
            val w = screen.width().toFloat(); val h = screen.height().toFloat(); val r = w * 0.028f
            val menu = RectF(w * 0.8425f - r, h * 0.048f - r, w * 0.8425f + r, h * 0.048f + r)
            resolveGold(mapOf(Analyzer.GoldStep.G1 to listOf(menu), Analyzer.GoldStep.G8 to listOf(act)), null, null, screen, circles)
            scheduleNext()
            return
        }
        val full = hw.copy(Bitmap.Config.ARGB_8888, false)
        recognizer.process(InputImage.fromBitmap(full, 0))
            .addOnSuccessListener { text ->
                if (running && Prefs.isQuest(this)) {
                    val scan = Analyzer.goldCandidates(text, full, Prefs.int(this, Prefs.KEY_GOLD_COIN_MIN))
                    val cands = scan.cands.mapValues { (_, rs) -> rs.map { RectF(it).apply { offset(winLeft.toFloat(), winTop.toFloat()) } } }
                    resolveGold(cands, scan.choice, scan.coins, screen, circles)
                }
                scheduleNext()
            }
            .addOnFailureListener { e ->
                show("文字認識エラー", e.message ?: "", emptyList(), screen, circles)
                scheduleNext()
            }
    }

    /**
     * ゴールド収集の手順を順番どおりに進める（修理と同じ考え方）。
     * ⑪で「新しい任務を選択」を光らせたら、画面が切り替わったあと⑥か⑦に戻ってくり返す。
     * 「退出」を光らせたら、画面が切り替わったあとクエストモードを終了してガイドOFFにする。
     */
    private fun resolveGold(
        cands: Map<Analyzer.GoldStep, List<RectF>>, choice: Analyzer.GoldChoice?, coins: Int?,
        screen: Rect, circles: List<Pair<RectF, Boolean>>,
    ) {
        val cur = Prefs.goldStep(this)
        if (cur == Analyzer.GoldStep.G11 && Analyzer.GoldStep.G11 !in cands) {
            when (goldChoice) {
                Analyzer.GoldChoice.NEW -> {
                    val back = listOf(Analyzer.GoldStep.G7, Analyzer.GoldStep.G6).firstOrNull { it in cands }
                    if (back != null) {
                        goldChoice = null
                        Prefs.setGoldStep(this, back)
                        show("ゴールド${back.label} ${back.action}", "くり返し", cands.getValue(back), screen, circles)
                        return
                    }
                }
                Analyzer.GoldChoice.EXIT -> {
                    goldChoice = null
                    show("ゴールド収集 終了", "コインが足りないためガイドOFFにしました", emptyList(), screen, circles)
                    Prefs.setMode(this, Prefs.MODE_OFF)
                    return
                }
                null -> {}
            }
        }
        val step = when {
            cur in cands -> cur
            else -> cur.nextCandidates.firstOrNull { it in cands }?.also { Prefs.setGoldStep(this, it) }
        }
        if (step == null) {
            val next = cur.next
            show("ゴールド${cur.label} 待機中", "次は ${next?.label ?: "—"}（${next?.action ?: ""}）の画面を待っています",
                emptyList(), screen, circles)
            return
        }
        if (step != Analyzer.GoldStep.G10) lootSince = 0L
        val rects = cands.getValue(step)
        when (step) {
            Analyzer.GoldStep.G10 -> {
                // ⑩ 戦利品の画面が出てから設定秒数待ってから光らせる
                val now = SystemClock.uptimeMillis()
                if (lootSince == 0L) lootSince = now
                val waitMs = Prefs.int(this, Prefs.KEY_GOLD_LOOT_WAIT) * 1000L
                val left = waitMs - (now - lootSince)
                if (left > 0) show("ゴールド⑩ 戦利品を確認", "あと %.0f 秒で光らせます".format(left / 1000f), emptyList(), screen, circles)
                else show("ゴールド⑩ 戦利品を確認", "", rects, screen, circles)
            }
            Analyzer.GoldStep.G11 -> {
                if (choice != null) goldChoice = choice
                val min = Prefs.int(this, Prefs.KEY_GOLD_COIN_MIN)
                val what = if (goldChoice == Analyzer.GoldChoice.NEW) "新しい任務を選択" else "退出"
                show("ゴールド⑪ ${what}を押す", "コイン ${coins ?: "?"}（必要 $min）", rects, screen, circles)
            }
            else -> show("ゴールド${step.label} ${step.action}", if (rects.isEmpty()) "押す場所を読み取れません" else "", rects, screen, circles)
        }
    }

    /**
     * 釣り（アタリ通知を統合）: 監視領域で指定色に近い画素の割合を測り、しきい値を超えた瞬間に
     * 振動・音で知らせ、検出中は領域を赤枠で光らせる。
     */
    private fun fishAnalyze(hw: Bitmap, screen: Rect, winLeft: Int, winTop: Int) {
        val w = screen.width().toFloat(); val h = screen.height().toFloat()
        val l = Prefs.int(this, Prefs.KEY_FISH_L); val t = Prefs.int(this, Prefs.KEY_FISH_T)
        val r = maxOf(l + 1, Prefs.int(this, Prefs.KEY_FISH_R)); val b = maxOf(t + 1, Prefs.int(this, Prefs.KEY_FISH_B))
        val region = RectF(screen.left + w * l / 100, screen.top + h * t / 100, screen.left + w * r / 100, screen.top + h * b / 100)
        val local = Rect(region.left.toInt() - winLeft, region.top.toInt() - winTop, region.right.toInt() - winLeft, region.bottom.toInt() - winTop)
        if (!local.intersect(0, 0, hw.width, hw.height) || local.isEmpty) {
            show("釣り 監視中", "監視領域が画面の外です", emptyList(), screen); return
        }
        val crop = Bitmap.createBitmap(hw, local.left, local.top, local.width(), local.height())
        val sw = if (crop.config == Bitmap.Config.HARDWARE) crop.copy(Bitmap.Config.ARGB_8888, false) else crop
        val px = IntArray(sw.width * sw.height)
        sw.getPixels(px, 0, sw.width, 0, 0, sw.width, sw.height)
        val target = Prefs.fishColor(this)
        val tr = android.graphics.Color.red(target); val tg = android.graphics.Color.green(target); val tb = android.graphics.Color.blue(target)
        val tol = Prefs.int(this, Prefs.KEY_FISH_TOL); val tol2 = tol * tol
        var hit = 0
        for (c in px) {
            val dr = android.graphics.Color.red(c) - tr; val dg = android.graphics.Color.green(c) - tg; val db = android.graphics.Color.blue(c) - tb
            if (dr * dr + dg * dg + db * db <= tol2) hit++
        }
        val ratio = if (px.isEmpty()) 0f else hit * 100f / px.size
        val th = Prefs.int(this, Prefs.KEY_FISH_TH) / 10f
        val detected = ratio >= th
        val circles = if (Prefs.bool(this, Prefs.KEY_SHOW_AREAS, false)) listOf(region to detected) else emptyList()
        // 釣りの最中にキャラクターが後退して、右下が釣りざおではなく方位磁石に変わったときは黄色の枠で知らせる
        val act = circle(screen, Prefs.KEY_ACT_X, Prefs.KEY_ACT_Y, Prefs.KEY_ACT_R)
        val compass = !detected && classifyAt(hw, act, winLeft, winTop) == Analyzer.Button.COMPASS
        val detail = "一致 %.1f%%（しきい値 %.1f%%）".format(ratio, th)
        when {
            detected -> show("釣り アタリ！", detail, listOf(region), screen, circles)
            compass -> show("釣り 方位磁石に戻った", "釣りざおのマークが出ていません", emptyList(), screen, circles, yellow = listOf(act))
            else -> show("釣り 監視中", detail, emptyList(), screen, circles)
        }

        val now = SystemClock.uptimeMillis()
        if (detected && !fishLast && now - fishAlertAt > 1000) {
            fishAlertAt = now
            if (Prefs.bool(this, Prefs.KEY_FISH_VIBRATE, true)) {
                getSystemService(android.os.VibratorManager::class.java).defaultVibrator
                    .vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 180, 80, 180), -1))
            }
            if (Prefs.bool(this, Prefs.KEY_FISH_SOUND, true)) {
                val tg2 = tone ?: android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 90).also { tone = it }
                tg2.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 250)
            }
        }
        fishLast = detected
    }

    /** 画面座標の円内で、アイコンの明るい緑の画素の割合（マイホーム判定用。家の中 48〜57% / フィールド 0%） */
    private fun greenRatio(hw: Bitmap, rect: RectF, winLeft: Int, winTop: Int): Float {
        val r = Rect(rect.left.toInt() - winLeft, rect.top.toInt() - winTop,
            rect.right.toInt() - winLeft, rect.bottom.toInt() - winTop)
        if (!r.intersect(0, 0, hw.width, hw.height) || r.isEmpty) return 0f
        val crop = Bitmap.createBitmap(hw, r.left, r.top, r.width(), r.height())
        val sw = if (crop.config == Bitmap.Config.HARDWARE) crop.copy(Bitmap.Config.ARGB_8888, false) else crop
        val px = IntArray(sw.width * sw.height)
        sw.getPixels(px, 0, sw.width, 0, 0, sw.width, sw.height)
        val cx = sw.width / 2f; val cy = sw.height / 2f; val rr = minOf(cx, cy) * minOf(cx, cy)
        var n = 0; var g = 0
        for (y in 0 until sw.height) for (x in 0 until sw.width) {
            val dx = x - cx; val dy = y - cy
            if (dx * dx + dy * dy > rr) continue
            val c = px[y * sw.width + x]
            val red = android.graphics.Color.red(c); val gr = android.graphics.Color.green(c); val bl = android.graphics.Color.blue(c)
            n++
            if (gr > 170 && gr - red > 40 && gr - bl > 10) g++
        }
        return if (n == 0) 0f else g.toFloat() / n
    }

    /** 全体マップ中央下の緑の家マークを色で探す（ビットマップ座標）。計測値: 中心 (49.4%, 94.2%) 付近 */
    private fun findHouse(bmp: Bitmap): RectF? {
        val w = bmp.width; val h = bmp.height
        val x0 = (w * 0.40f).toInt(); val x1 = (w * 0.56f).toInt()
        val y0 = (h * 0.88f).toInt(); val y1 = h
        val px = IntArray((x1 - x0) * (y1 - y0))
        bmp.getPixels(px, 0, x1 - x0, x0, y0, x1 - x0, y1 - y0)
        var n = 0; var sx = 0L; var sy = 0L
        for (y in 0 until y1 - y0 step 2) for (x in 0 until x1 - x0 step 2) {
            val c = px[y * (x1 - x0) + x]
            val r = android.graphics.Color.red(c); val g = android.graphics.Color.green(c); val b = android.graphics.Color.blue(c)
            if (g > 150 && g - r > 80 && g - b > 40) { n++; sx += x; sy += y }
        }
        if (n < 40) return null
        val cx = x0 + sx.toFloat() / n
        val cy = y0 + sy.toFloat() / n
        val rad = w * 0.038f
        return RectF(cx - rad, cy - rad, cx + rad, cy + rad)
    }

    private fun show(
        step: String, detail: String, rects: List<RectF>, screen: Rect,
        circles: List<Pair<RectF, Boolean>> = emptyList(),
        yellow: List<RectF> = emptyList(),
    ) {
        Live.step = step
        Live.detail = detail
        view?.show(rects, circles, yellow)
        updateAutoTap(step, rects)
        // 黄色の枠: 釣りモード改④（釣り場）は枠内を押して上にずらし一覧をスクロールする。
        // 釣りで方位磁石に戻ったときは画面中央を押して上にずらし前に進む
        updateForward(yellow, spotScroll = step.startsWith("釣り改"))
    }

    // ---------------------------------------------------------------- auto tap

    private var tapStep: String? = null   // タップを予約している手順
    private var tapRect: RectF? = null    // 最新の赤枠（タップ時はこの中心を押す）
    private val tapRunnable = Runnable { fireTap() }

    /** 赤枠が出たらタップを予約し、赤枠が消えたら取り消す。 */
    private fun updateAutoTap(step: String, rects: List<RectF>) {
        if (!running || menuOpen || rects.isEmpty() || !Prefs.bool(this, Prefs.KEY_AUTO_TAP, false)) {
            cancelTap()
            return
        }
        tapRect = rects[0]
        if (tapStep != step) {
            tapStep = step
            scheduleTap()
        }
    }

    /** 釣りのアタリの赤枠か（釣りは待ち時間を短くし、1 回だけタップする） */
    private fun isFishTap() = tapStep?.startsWith("釣り ") == true // 「釣り改…」（釣りモード改の①〜⑤）は含めない

    private fun scheduleTap() {
        handler.removeCallbacks(tapRunnable)
        val fish = isFishTap()
        val jitter = Prefs.int(this, if (fish) Prefs.KEY_FISH_TAP_JITTER else Prefs.KEY_TAP_JITTER)
        val wait = Prefs.int(this, if (fish) Prefs.KEY_FISH_TAP_WAIT else Prefs.KEY_TAP_WAIT)
        val delay = wait + if (jitter > 0) Random.nextInt(jitter + 1) else 0
        handler.postDelayed(tapRunnable, delay.toLong())
    }

    private fun cancelTap() {
        handler.removeCallbacks(tapRunnable)
        tapStep = null
        tapRect = null
    }

    private fun fireTap() {
        val r = tapRect ?: return
        if (!running || menuOpen) return
        val path = Path().apply { moveTo(r.centerX(), r.centerY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        if (!dispatchGesture(gesture, null, null)) {
            Live.detail = "自動タップできません（ユーザー補助を一度オフ→オンにしてください）"
        }
        // 同じ赤枠が出たままなら（タップが効かなかったら）、また待ち時間をおいて押し直す。
        // 釣りはアタリ 1 回につき 1 回だけ（押し直すと釣り上げ後の操作を邪魔するため）
        if (!isFishTap()) scheduleTap()
    }

    // ---------------------------------------------------------------- forward (yellow frame)

    private var fwdPending = false
    private var fwdSpot: RectF? = null // 釣りモード改④の黄色の枠（null なら画面中央で前進）
    private val fwdRunnable = Runnable { fireForward() }

    /**
     * 釣りで黄色の枠（方位磁石に戻った）が出たら、待ち時間のあとに画面中央を押したまま
     * 上へ少しずらして 1 秒保持する（移動スティックを前に倒す＝W キーの代わり）。
     * 釣りモード改④の黄色の枠（釣り場）は、枠内を押したまま 0.5 秒で上へずらして 1 秒保持する（一覧のスクロール）。
     * 黄色の枠が出たままなら、また待ってからやり直す。
     */
    private fun updateForward(yellow: List<RectF>, spotScroll: Boolean) {
        if (!running || menuOpen || yellow.isEmpty() || !Prefs.bool(this, Prefs.KEY_AUTO_TAP, false)) {
            cancelForward()
            return
        }
        fwdSpot = if (spotScroll) yellow[0] else null
        if (!fwdPending) {
            fwdPending = true
            scheduleForward(0)
        }
    }

    private fun scheduleForward(extra: Long) {
        handler.removeCallbacks(fwdRunnable)
        val jitter = Prefs.int(this, Prefs.KEY_TAP_JITTER)
        val delay = Prefs.int(this, Prefs.KEY_TAP_WAIT) + if (jitter > 0) Random.nextInt(jitter + 1) else 0
        handler.postDelayed(fwdRunnable, extra + delay)
    }

    private fun cancelForward() {
        handler.removeCallbacks(fwdRunnable)
        fwdPending = false
        fwdSpot = null
    }

    private fun fireForward() {
        if (!running || menuOpen) return
        val b = windowManager?.maximumWindowMetrics?.bounds ?: return
        val spot = fwdSpot
        // 釣り場の一覧は枠の中心から、前進は画面の中央から
        val cx = spot?.centerX() ?: b.exactCenterX()
        val cy = spot?.centerY() ?: b.exactCenterY()
        val ty = cy - b.height() * 0.08f // 上へ画面の高さの 8% ずらす
        val holdMs = if (spot != null) 1000L else Prefs.int(this, Prefs.KEY_FWD_HOLD).toLong()
        val moveMs = if (spot != null) 500L else 150L
        // ① 押して上へずらす（指は離さない）→ ② その位置で holdMs 保持してから離す
        val move = GestureDescription.StrokeDescription(Path().apply { moveTo(cx, cy); lineTo(cx, ty) }, 0, moveMs, true)
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(move).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                val hold = move.continueStroke(Path().apply { moveTo(cx, ty) }, 0, holdMs, false)
                dispatchGesture(GestureDescription.Builder().addStroke(hold).build(), null, null)
            }
        }, null)
        if (!ok) Live.detail = "前進の操作ができません（ユーザー補助を一度オフ→オンにしてください）"
        // 操作が終わったあと、黄色の枠が出たままなら、また待ち時間をおいてやり直す
        scheduleForward(moveMs + holdMs)
    }

    /** 画面座標の円（右下のボタンなど）の状態を色で判定する */
    private fun classifyAt(hw: Bitmap, rect: RectF, winLeft: Int, winTop: Int): Analyzer.Button {
        val local = Rect(rect.left.toInt() - winLeft, rect.top.toInt() - winTop, rect.right.toInt() - winLeft, rect.bottom.toInt() - winTop)
        if (!local.intersect(0, 0, hw.width, hw.height) || local.isEmpty) return Analyzer.Button.OTHER
        val crop = Bitmap.createBitmap(hw, local.left, local.top, local.width(), local.height())
        val sw = if (crop.config == Bitmap.Config.HARDWARE) crop.copy(Bitmap.Config.ARGB_8888, false) else crop
        val px = IntArray(sw.width * sw.height)
        sw.getPixels(px, 0, sw.width, 0, 0, sw.width, sw.height)
        return Analyzer.classifyButton(px, sw.width, sw.height)
    }
}
