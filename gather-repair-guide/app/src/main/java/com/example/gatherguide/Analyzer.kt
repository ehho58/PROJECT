package com.example.gatherguide

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import com.google.mlkit.vision.text.Text
import kotlin.math.max
import kotlin.math.min

/** 画面の判定ロジック（色による右下ボタンの状態判定と、文字認識結果からの手順判定）。 */
object Analyzer {

    enum class Button { COMPASS, MOVING, OTHER }

    /**
     * 右下ボタンの状態。スクリーンショットの計測値:
     *  方位磁石: 白 14% / 赤 1.5〜2% / 薄緑 0% / 暗色 3%（針の向きが変わっても割合は同じ）
     *  移動・採集中（四角）: 薄緑 62% / 白 34%
     *  バッグ画面など: 暗色 96% 以上（白・赤がほぼ 0%）
     *  ボタンは半透明で背景が透けるため、暗さ（草むら等で 78%）や背景色は判定に使わない
     */
    fun classifyButton(px: IntArray, w: Int, h: Int): Button {
        val cx = w / 2f
        val cy = h / 2f
        val r2 = (min(w, h) / 2f).let { it * it }
        var n = 0; var white = 0; var lgreen = 0; var red = 0
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - cx; val dy = y - cy
            if (dx * dx + dy * dy > r2) continue
            val c = px[y * w + x]
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            n++
            if (min(r, min(g, b)) > 225) white++
            if (g > 190 && r < 170 && b < 190 && g - r > 50) lgreen++
            if (r > 170 && g < 90 && b < 90) red++
        }
        if (n == 0) return Button.OTHER
        val fw = white.toFloat() / n
        val fg = lgreen.toFloat() / n
        val fr = red.toFloat() / n
        return when {
            fg > 0.30f -> Button.MOVING
            fg < 0.10f && fw in 0.05f..0.45f && fr in 0.004f..0.12f -> Button.COMPASS
            else -> Button.OTHER
        }
    }

    class Result(val step: String, val detail: String, val rects: List<RectF>)

    private class Line(val text: String, val box: Rect, val raw: Text.Line)

    /**
     * 行の中の keyword 部分だけの矩形を返す。
     * 文字認識は「アイテム ファッション 乗り物・ペット」のように隣のタブまで 1 行にまとめることがあるため、
     * 1 文字ごとの位置（symbol）から該当部分だけを切り出す。取れない場合は文字数の比率で按分する。
     */
    private fun subBox(line: Line, keyword: String): Rect {
        val symbols = line.raw.elements.flatMap { it.symbols }
            .filter { it.boundingBox != null && it.text.isNotBlank() }
        val joined = symbols.joinToString("") { it.text }
        val i = joined.indexOf(keyword)
        if (i >= 0 && symbols.size == joined.length) {
            val r = Rect(symbols[i].boundingBox!!)
            for (k in i + 1 until i + keyword.length) r.union(symbols[k].boundingBox!!)
            return r
        }
        // 単語（element）単位で分かれていれば、その単語の矩形を使う
        line.raw.elements.firstOrNull { it.text.replace(Regex("\\s"), "") == keyword }
            ?.boundingBox?.let { return it }
        val j = line.text.indexOf(keyword)
        if (j < 0 || line.text.isEmpty()) return line.box
        val unit = line.box.width().toFloat() / line.text.length
        return Rect(
            (line.box.left + unit * j).toInt(), line.box.top,
            (line.box.left + unit * (j + keyword.length)).toInt(), line.box.bottom,
        )
    }

    private fun linesOf(text: Text) = text.textBlocks.flatMap { it.lines }.mapNotNull { l ->
        l.boundingBox?.let { Line(l.text.replace(Regex("\\s"), ""), it, l) }
    }

    /** 「クエストに必要なアイテムがありません」（道具が壊れた）が出ているか */
    fun hasBrokenDialog(text: Text) = linesOf(text).any { it.text.contains("クエストに必要なアイテム") }

    /** 採取モードの画面判定（座標はビットマップ座標） */
    fun analyzeText(text: Text, bmp: Bitmap, target: String): Result =
        gatherText(linesOf(text), bmp, bmp.width.toFloat(), bmp.height.toFloat(), target)

    /** 修理モードの手順。この順番でしか進まない */
    /**
     * optional = 条件付きの手順（その画面が出なければ飛ばして次へ進んでよい）
     * sticky = 画面の読み取りが一瞬途切れても、次の手順の画面になるまで枠を出し続ける（真ん中を光らせる手順）
     */
    enum class RepairStep(
        val label: String, val action: String,
        val optional: Boolean = false, val sticky: Boolean = false,
    ) {
        S1("①", "キャンセルを押す"),
        S1_1("①-1", "×で詳細を閉じる"),
        S1_2("①-2", "×でバッグを閉じる"),
        S2("②", "マップを開く"),
        S3("③", "家のマークを押す"),
        S4("④", "即時移動を押す"),
        S5("⑤", "バッグを開く"),
        S6("⑥", "装備枠を押す"),
        S7("⑦", "刻印強化しに行くを押す"),
        S7_1("⑦-1", "退出を押す"),
        S7_2("⑦-2", "スキップを押す", optional = true),
        S8("⑧", "修理を押す"),
        S9("⑨", "会話を進める", sticky = true),
        S10("⑩", "全部修理を押す"),
        S11("⑪", "修理を押す"),
        S12("⑫", "会話を進める（修理完了）", sticky = true),
        S12_1("⑫-1", "会話終了を押す", optional = true),
        S12_2("⑫-2", "会話を進める", optional = true, sticky = true),
        S13("⑬", "フィールドに戻った（採取モードへ）");

        val next: RepairStep? get() = entries.getOrNull(ordinal + 1)

        /** 今の手順のあとに進める手順（次が条件付きなら、その次も含む） */
        val nextCandidates: List<RepairStep>
            get() {
                val out = ArrayList<RepairStep>()
                var n = next
                while (n != null) {
                    out += n
                    if (!n.optional) break
                    n = n.next
                }
                return out
            }
        val prev: RepairStep? get() = entries.getOrNull(ordinal - 1)
    }

    /**
     * 修理モードで、いまの画面がどの手順の画面に当てはまるかを列挙する（複数当てはまることもある）。
     * どれを採用するか（今の手順か、すぐ次の手順だけ）は GuideService 側で決める。
     * ② ⑤（フィールド・マイホーム）は右下ボタンの色で判定するのでここには含まない。
     * ③ の家マークは色で探すので、矩形は空で返す。
     */
    fun repairCandidates(text: Text, bmp: Bitmap): Map<RepairStep, List<RectF>> {
        val lines = linesOf(text)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        fun find(k: String) = lines.firstOrNull { it.text.contains(k) }
        val out = LinkedHashMap<RepairStep, List<RectF>>()

        val dialog = find("クエストに必要なアイテム") != null
        val detailLink = lines.any { it.text.startsWith("入手方法") }
        val exitDialog = find("マイホームから退出") != null || find("外に出ますか") != null
        // 退出ダイアログの後ろに「刻印強化しに行く」が透けて見えるので、ダイアログ中は⑦と判定しない
        val goEngrave = if (exitDialog) null else find("刻印強化しに行")
        val bagScreen = lines.any {
            (it.text.contains("アイテム") || it.text.contains("装備")) && it.box.centerY() > h * 0.85f && it.box.right > w * 0.5f
        }
        val done = find("修理、完了") ?: find("修理完了")
        val close = RectF(w * 0.94f, h * 0.048f - w * 0.03f, w - 4f, h * 0.048f + w * 0.03f)

        // ① 道具が壊れた →「キャンセル」
        if (dialog) {
            val cancel = find("キャンセル")
            out[RepairStep.S1] = listOfNotNull(cancel?.let { pad(subBox(it, "キャンセル"), it.box.height() * 0.6f) })
        }
        // ①-1 アイテムの詳細 → 右上の×
        if (!dialog && detailLink) out[RepairStep.S1_1] = listOf(close)
        // ①-2 バッグ画面 → 右上の×
        if (!dialog && !detailLink && goEngrave == null && bagScreen) out[RepairStep.S1_2] = listOf(close)
        // ③ 全体マップ（下部に「マップ」「アルバイト」のタブ）
        if (find("アルバイト") != null && lines.any { it.text.contains("マップ") && it.box.centerY() > h * 0.85f }) {
            out[RepairStep.S3] = emptyList()
        }
        // ④ マイホームの詳細 →「即時移動」ボタン（幅 39%）
        find("即時移動")?.let { l ->
            val b = subBox(l, "即時移動")
            val cx = b.exactCenterX()
            out[RepairStep.S4] = listOf(RectF(cx - w * 0.195f, b.top - b.height() * 0.9f, cx + w * 0.195f, b.bottom + b.height() * 0.9f))
        }
        // ⑥ バッグ画面 → 左の列の下から 3 つめの装備枠（位置固定）
        if (!dialog && !detailLink && goEngrave == null && bagScreen) {
            out[RepairStep.S6] = listOf(RectF(w * 0.061f, h * 0.384f, w * 0.118f, h * 0.476f))
        }
        // ⑦ 装備の詳細 →「刻印強化しに行く」
        goEngrave?.let { l ->
            val b = subBox(l, l.text.substring(l.text.indexOf("刻印強化")))
            out[RepairStep.S7] = listOf(RectF(b.left - w * 0.04f, b.top - b.height() * 0.7f, b.right + w * 0.015f, b.bottom + b.height() * 0.7f))
        }
        // ⑦-1 マイホームから退出 →「退出」ボタン（文字の左右に広げてボタン全体を囲む）
        if (exitDialog) {
            val btn = lines.filter { it.text == "退出" && it.box.centerY() > h * 0.7f }.maxByOrNull { it.box.centerY() }
            out[RepairStep.S7_1] = listOf(
                if (btn != null) {
                    val cx = btn.box.exactCenterX()
                    RectF(cx - w * 0.088f, btn.box.top - btn.box.height() * 0.9f, cx + w * 0.088f, btn.box.bottom + btn.box.height() * 0.9f)
                } else RectF(w * 0.503f, h * 0.84f, w * 0.673f, h * 0.92f)
            )
        }
        // ⑦-2（条件付き）「いらっしゃい 常連さん」で右上に「スキップ」がある →「スキップ」
        val skip = lines.firstOrNull { it.text.contains("スキップ") && it.box.centerX() > w * 0.75f && it.box.centerY() < h * 0.15f }
        if (skip != null && (find("いらっしゃい") != null || find("常連さん") != null)) {
            val b = subBox(skip, "スキップ")
            out[RepairStep.S7_2] = listOf(RectF(b.left - w * 0.018f, b.top - b.height() * 0.5f, b.right + w * 0.018f, b.bottom + b.height() * 0.5f))
        }
        // ⑧ 鍛冶屋との会話（選択肢あり）→「修理」ボタン
        if (find("会話終了") != null) {
            val btn = lines.firstOrNull { it.text == "修理" || (it.text.startsWith("修理") && it.text.length <= 3) }
            out[RepairStep.S8] = listOfNotNull(btn?.let {
                val b = subBox(it, "修理")
                RectF(b.left - w * 0.015f, b.top - b.height() * 0.8f, b.left + w * 0.17f, b.bottom + b.height() * 0.8f)
            })
        }
        // ⑨ 会話（選択肢なし）→ 真ん中
        if (find("会話ログ") != null && find("会話終了") == null && done == null) {
            out[RepairStep.S9] = listOf(center(w, h))
        }
        // ⑩ 修理画面 →「全部修理」（左の金額も含める）
        find("全部修理")?.let { l ->
            val b = subBox(l, "全部修理")
            out[RepairStep.S10] = listOf(RectF(b.left - w * 0.08f, b.top - b.height() * 0.6f, b.right + w * 0.015f, b.bottom + b.height() * 0.6f))
        }
        // ⑪ 修理の確認 → 真ん中下の「修理」ボタン（幅 39%）
        if (find("修理しますか") != null) {
            val btn = lines.filter { it.text.endsWith("修理") && it.box.centerY() > h * 0.8f }.maxByOrNull { it.box.centerY() }
            out[RepairStep.S11] = listOf(
                if (btn != null) RectF(w * 0.305f, btn.box.top - btn.box.height() * 0.8f, w * 0.695f, btn.box.bottom + btn.box.height() * 0.8f)
                else RectF(w * 0.305f, h * 0.888f, w * 0.695f, h * 0.968f)
            )
        }
        // ⑫ 修理完了 → 真ん中
        val talkEnd = find("会話終了")
        if (done != null && talkEnd == null) out[RepairStep.S12] = listOf(center(w, h))
        // ⑫-1（条件付き）修理完了のあと下部に「会話終了」→「会話終了」ボタン
        if (done != null && talkEnd != null && talkEnd.box.centerY() > h * 0.8f) {
            val b = subBox(talkEnd, "会話終了")
            out[RepairStep.S12_1] = listOf(RectF(b.left - w * 0.03f, b.top - b.height() * 0.7f, b.right + w * 0.015f, b.bottom + b.height() * 0.7f))
        }
        // ⑫-2（条件付き）そのあと選択肢のない会話が続く → 真ん中
        if (find("会話ログ") != null && talkEnd == null) out[RepairStep.S12_2] = listOf(center(w, h))
        return out
    }

    /**
     * 狩り場の入場画面（採取モード）
     *  A.「入場しますか」のダイアログ → ダイアログ下部の緑の「入場」
     *  B. 右下の「入場」ボタンにコイン数がある →  左の一覧のいちばん上の「選択済み」
     *  C. 右下の「入場」ボタンにコイン数がない → 右下の「入場」
     */
    private fun enterScreen(lines: List<Line>, w: Float, h: Float): Result? {
        val digits = Regex("\\d")
        // A. ダイアログ（後ろに右下の「入場」が透けて見えるので先に判定する）
        if (lines.any { it.text.contains("入場しますか") }) {
            val btn = lines.filter { it.text.endsWith("入場") && !it.text.contains("しますか") && it.box.centerY() > h * 0.8f && it.box.centerX() < w * 0.7f }
                .maxByOrNull { it.box.centerY() }
            val rect = if (btn != null) {
                val b = subBox(btn, "入場")
                val cx = b.exactCenterX()
                RectF(cx - w * 0.088f, b.top - b.height() * 0.9f, cx + w * 0.088f, b.bottom + b.height() * 0.9f)
            } else RectF(w * 0.503f, h * 0.838f, w * 0.673f, h * 0.918f)
            return Result("入場 ダイアログの入場を押す", "", listOf(rect))
        }
        // 右下の「入場」ボタン
        val enter = lines.filter { it.text.endsWith("入場") && it.box.centerX() > w * 0.7f && it.box.centerY() > h * 0.85f }
            .maxByOrNull { it.box.centerY() } ?: return null
        val eb = subBox(enter, "入場")
        // コイン数: 同じ行の「入場」より前に数字がある、または同じ高さで「入場」の左（ボタン内）に数字の行がある
        val before = enter.text.substringBefore("入場")
        val hasCoin = digits.containsMatchIn(before) || lines.any {
            it !== enter && digits.containsMatchIn(it.text) &&
                kotlin.math.abs(it.box.centerY() - eb.centerY()) < eb.height() &&
                it.box.right <= eb.left + 4 && it.box.left > w * 0.68f
        }
        if (hasCoin) {
            // B. 左の一覧でいちばん上の「選択済み」
            val sel = lines.filter { it.text.contains("選択済") && it.box.centerX() < w * 0.5f }.minByOrNull { it.box.top }
                ?: return Result("入場 選択済みを押す", "「選択済み」を読み取れません", emptyList())
            val b = subBox(sel, sel.text.substring(sel.text.indexOf("選択済")))
            return Result("入場 選択済みを押す", "", listOf(RectF(b.left - w * 0.02f, b.top - b.height() * 0.6f, b.right + w * 0.02f, b.bottom + b.height() * 0.6f)))
        }
        // C. 右下の「入場」（ボタンは幅 23%）
        val cx = eb.exactCenterX()
        return Result("入場 入場を押す", "", listOf(RectF(cx - w * 0.115f, eb.top - eb.height() * 0.9f, cx + w * 0.115f, eb.bottom + eb.height() * 0.9f)))
    }

    // ================================================================ クエスト：ゴールド収集

    /** ゴールド収集の手順。この順番でしか進まない（⑪で「新しい任務を選択」なら⑥⑦に戻ってくり返す） */
    enum class GoldStep(val label: String, val action: String, val optional: Boolean = false) {
        G1("①", "右上のメニューを開く"),
        // すばやく押すと②の画面を確認する前に切り替わることがあるため条件付き
        G2("②", "成長ガイドを押す", optional = true),
        G3("③", "レベルを押す"),
        G4("④", "ゴールドを押す"),
        G5("⑤", "今すぐ移動を押す"),
        G5_1("⑤-1", "退出を押す", optional = true),
        G6("⑥", "HARDを押す"),
        G7("⑦", "入場（任務開始）を押す"),
        // 狩り場の中で「任務開始」した2周目以降は、方位磁石の画面を通らずに戦闘に入ることがあるため条件付き
        G8("⑧", "方位磁石（狩り場で戦う）", optional = true),
        G9("⑨", "画面を押す"),
        G10("⑩", "戦利品を確認"),
        G11("⑪", "コイン数で次を選ぶ");

        val next: GoldStep? get() = entries.getOrNull(ordinal + 1)
        val prev: GoldStep? get() = entries.getOrNull(ordinal - 1)
        val nextCandidates: List<GoldStep>
            get() {
                val out = ArrayList<GoldStep>()
                var n = next
                while (n != null) { out += n; if (!n.optional) break; n = n.next }
                return out
            }
    }

    /** ⑪ の分岐 */
    enum class GoldChoice { NEW, EXIT }

    class GoldScan(val cands: Map<GoldStep, List<RectF>>, val coins: Int?, val choice: GoldChoice?)

    /**
     * ゴールド収集で、いまの画面がどの手順に当てはまるかを列挙する（文字認識で判定できるもの）。
     * ①⑧（方位磁石の画面）は色で判定するので GuideService 側で足す。
     */
    fun goldCandidates(text: Text, bmp: Bitmap, coinMin: Int): GoldScan {
        val lines = linesOf(text)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        fun find(k: String) = lines.firstOrNull { it.text.contains(k) }
        val out = LinkedHashMap<GoldStep, List<RectF>>()
        var coins: Int? = null
        var choice: GoldChoice? = null

        // ② ゲームのメニュー →「成長ガイド」（上の電球アイコンも含める）
        find("成長ガイド")?.takeIf { find("環境設定") != null || find("キャッシュ") != null }?.let { l ->
            val b = subBox(l, "成長ガイド"); val lh = b.height().toFloat()
            out[GoldStep.G2] = listOf(RectF(b.left - w * 0.01f, b.top - lh * 2.6f, b.right + w * 0.01f, b.bottom + lh * 0.5f))
        }
        // ③ コンテンツガイド → 左のサイドメニューの「レベル」（上の「Lv.」も含める）
        //   サイドメニューの文字は暗い背景に灰色で読み取りにくいので、見出しかサイドメニューのどれかが読めれば③の画面とし、
        //   「レベル」が読めなければ決まった位置（左端、縦 39% 付近）に枠を出す
        val sideMenu = lines.any { l -> l.box.centerX() < w * 0.1f && listOf("戦闘力", "生活力", "魅力", "コンテンツ").any { l.text.contains(it) } }
        if ((find("コンテンツガイド") != null || sideMenu) && find("レベルガイド") == null) {
            val lv = lines.firstOrNull { it.text.contains("レベル") && it.box.centerX() < w * 0.1f }
            out[GoldStep.G3] = listOf(
                if (lv != null) {
                    val b = subBox(lv, "レベル"); val lh = b.height().toFloat(); val cx = b.exactCenterX()
                    RectF(cx - w * 0.045f, b.top - lh * 2.4f, cx + w * 0.045f, b.bottom + lh * 0.5f)
                } else RectF(w * 0.008f, h * 0.345f, w * 0.092f, h * 0.44f)
            )
        }
        // ④⑤ レベルガイド:「ゴールド」タブが未選択なら④、選択中（黄色）なら⑤「今すぐ移動」
        if (find("レベルガイド") != null) {
            val tab = lines.firstOrNull { it.text.contains("ゴールド") && it.box.centerX() > w * 0.55f && it.box.exactCenterY() in h * 0.3f..h * 0.42f }
            if (tab != null) {
                val b = subBox(tab, "ゴールド"); val lh = b.height().toFloat()
                val tabRect = RectF(b.left - lh * 2.2f, b.top - lh * 0.6f, b.right + lh * 0.8f, b.bottom + lh * 0.6f)
                val selected = ratio(bmp, tabRect) { r, g, bl -> r > 200 && g > 140 && bl < 110 } > 0.25f
                if (!selected) out[GoldStep.G4] = listOf(tabRect)
                else {
                    val go = lines.filter { it.text.contains("今すぐ移動") }.minByOrNull { it.box.top }
                    if (go != null) {
                        val gb = subBox(go, "今すぐ移動"); val cx = gb.exactCenterX()
                        out[GoldStep.G5] = listOf(RectF(cx - w * 0.066f, gb.top - gb.height() * 0.9f, cx + w * 0.066f, gb.bottom + gb.height() * 0.9f))
                    }
                }
            }
        }
        // ⑤-1（条件付き）マイホームから退出 →「退出」
        exitDialogButton(lines, w, h)?.let { out[GoldStep.G5_1] = listOf(it) }
        // ⑥⑦ 狩り場の画面（上部に NORMAL / HARD、右下に「入場」）
        val hard = lines.firstOrNull { it.text.contains("HARD") && it.box.centerY() < h * 0.2f }
        // 右下のボタン: 狩り場の外からは「入場」、狩り場の中で新しい任務を選んだあとは「任務開始」
        val enter = lines.filter { (it.text.endsWith("入場") || it.text.contains("任務開始")) && it.box.centerX() > w * 0.7f && it.box.centerY() > h * 0.85f }.maxByOrNull { it.box.centerY() }
        if (find("入場しますか") != null) {
            // 入場の確認ダイアログが出た場合も⑦として緑の「入場」を光らせる
            val btn = lines.filter { it.text.endsWith("入場") && !it.text.contains("しますか") && it.box.centerY() > h * 0.8f && it.box.centerX() < w * 0.7f }.maxByOrNull { it.box.centerY() }
            out[GoldStep.G7] = listOf(btn?.let { val b = subBox(it, "入場"); val cx = b.exactCenterX()
                RectF(cx - w * 0.088f, b.top - b.height() * 0.9f, cx + w * 0.088f, b.bottom + b.height() * 0.9f) }
                ?: RectF(w * 0.503f, h * 0.838f, w * 0.673f, h * 0.918f))
        } else if (hard != null && enter != null) {
            val hb = subBox(hard, "HARD"); val lh = hb.height().toFloat()
            val hardRect = RectF(hb.left - lh * 0.6f, hb.top - lh * 0.4f, hb.right + lh * 0.9f, hb.bottom + lh * 0.4f)
            val hardSelected = ratio(bmp, RectF(hb)) { r, g, bl -> r > 190 && g > 130 && bl < 110 } > 0.05f
            if (!hardSelected) out[GoldStep.G6] = listOf(hardRect)
            else {
                val eb = subBox(enter, if (enter.text.contains("任務開始")) "任務開始" else "入場"); val cx = eb.exactCenterX()
                out[GoldStep.G7] = listOf(RectF(cx - w * 0.115f, eb.top - eb.height() * 0.9f, cx + w * 0.115f, eb.bottom + eb.height() * 0.9f))
            }
        }
        // ⑨ 狩り場クリア →「画面を押してください」
        find("画面を押して")?.let { l -> out[GoldStep.G9] = listOf(pad(subBox(l, l.text.substring(l.text.indexOf("画面を押して"))), l.box.height() * 0.6f)) }
        // ⑩⑪ 発見した戦利品
        val stay = find("滞在する") ?: find("新しい任務")
        if (stay == null) {
            find("発見した戦利品")?.let { l -> out[GoldStep.G10] = listOf(pad(subBox(l, "発見した戦利品"), l.box.height() * 0.6f)) }
        } else {
            coins = readCoins(lines, w, h)
            if (coins != null && coins >= coinMin) {
                val nw = find("新しい任務")
                if (nw != null) {
                    val b = subBox(nw, nw.text.substring(nw.text.indexOf("新しい任務")))
                    out[GoldStep.G11] = listOf(RectF(b.left - w * 0.02f, b.top - b.height() * 1.1f, b.right + w * 0.02f, b.bottom + b.height() * 1.1f))
                    choice = GoldChoice.NEW
                }
            } else if (coins == null) {
                // コイン数を読み取れないときは⑪として待つ（枠は出さない）
                out[GoldStep.G11] = emptyList()
            } else {
                // 下部の3つのボタンが1行にまとめて読まれることがあるので、行の中の「退出」の部分だけを使う
                val ex = lines.filter { it.text.contains("退出") && it.box.centerY() > h * 0.8f }.minByOrNull { it.box.centerX() }
                if (ex != null) {
                    val b = subBox(ex, "退出"); val cx = b.exactCenterX()
                    out[GoldStep.G11] = listOf(RectF(cx - w * 0.06f, b.top - b.height() * 0.9f, cx + w * 0.06f, b.bottom + b.height() * 0.9f))
                    choice = GoldChoice.EXIT
                }
            }
        }
        return GoldScan(out, coins, choice)
    }

    // ================================================================ 釣りモード改

    /** 釣りモード改の手順。この順番でしか進まない。K6 は従来の釣りモードと同じ監視 */
    enum class FishKStep(val label: String, val action: String) {
        K1("①", "左上の顔アイコンを押す"),
        K2("②", "生活スキルを押す"),
        K3("③", "釣りを押す"),
        K4("④", "釣り場を選ぶ"),
        K5("⑤", "釣り場に移動を押す"),
        K6("⑥", "釣り（アタリを監視）");

        val next: FishKStep? get() = entries.getOrNull(ordinal + 1)
        val prev: FishKStep? get() = entries.getOrNull(ordinal - 1)
    }

    /** yellow: K4 で選んだ釣り場が見えず、黄色の枠でスクロールを促しているとき */
    class FishKScan(val cands: Map<FishKStep, List<RectF>>, val yellow: Boolean)

    /** 釣りモード改で、いまの画面がどの手順に当てはまるか（文字認識で判定できるもの。①は色で判定） */
    fun fishkCandidates(text: Text, bmp: Bitmap, spotName: String): FishKScan {
        val lines = linesOf(text)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val out = LinkedHashMap<FishKStep, List<RectF>>()
        var yellow = false

        val moveLink = lines.firstOrNull { it.text.contains("釣り場に移動") }
        val skillTitle = lines.any { it.text.contains("生活スキル") && it.box.centerX() > w * 0.1f && it.box.centerY() < h * 0.1f }
        val spotLines = lines.filter { l -> l.box.centerX() > w * 0.5f && Prefs.FISH_SPOTS.any { l.text.contains(it.name) } }
        val sideMenu = lines.any { l -> l.box.centerX() < w * 0.1f && listOf("マイページ", "戦闘スキル", "クラス").any { l.text.contains(it) } }

        if (moveLink != null) {
            // ⑤ 釣り場の詳細 →「釣り場に移動」
            out[FishKStep.K5] = listOf(pad(subBox(moveLink, "釣り場に移動"), moveLink.box.height() * 0.6f))
        } else if (spotLines.isNotEmpty()) {
            // ④ 釣り場の一覧: 選んだ釣り場なら赤、見えなければ「小さな釣り場」か、いちばん上に見えている釣り場を黄色
            fun row(l: Line): RectF {
                val cy = l.box.exactCenterY()
                return RectF(w * 0.553f, cy - h * 0.052f, w * 0.947f, cy + h * 0.052f)
            }
            val sel = spotLines.firstOrNull { it.text.contains(spotName) }
            if (sel != null) out[FishKStep.K4] = listOf(row(sel))
            else {
                val small = spotLines.firstOrNull { it.text.contains("小さな釣り場") } ?: spotLines.minByOrNull { it.box.top }!!
                out[FishKStep.K4] = listOf(row(small))
                yellow = true
            }
        } else if (skillTitle) {
            // ③ 生活スキルの一覧 →「釣り」（アイコンとレベルも含めた枠）
            val fish = lines.firstOrNull { it.text == "釣り" && it.box.centerX() < w * 0.55f }
            if (fish != null) {
                val cx = fish.box.exactCenterX()
                out[FishKStep.K3] = listOf(RectF(cx - w * 0.05f, fish.box.top - h * 0.145f, cx + w * 0.05f, fish.box.bottom + h * 0.06f))
            } else {
                out[FishKStep.K3] = listOf(RectF(w * 0.118f, h * 0.37f, w * 0.219f, h * 0.61f))
            }
        } else if (sideMenu) {
            // ② マイページ → 左の「生活スキル」（読めなければ決まった位置）
            val lv = lines.firstOrNull { it.text.contains("生活スキル") && it.box.centerX() < w * 0.1f }
            out[FishKStep.K2] = listOf(
                if (lv != null) {
                    val b = subBox(lv, "生活スキル"); val lh = b.height().toFloat()
                    RectF(b.left - w * 0.008f, b.top - lh * 2.4f, b.right + w * 0.008f, b.bottom + lh * 0.5f)
                } else RectF(w * 0.008f, h * 0.525f, w * 0.092f, h * 0.625f)
            )
        }
        return FishKScan(out, yellow)
    }

    /** 右上のコイン数（銀色のコインの横の数字＝右上でいちばん右にある数字）を読む */
    private fun readCoins(lines: List<Line>, w: Float, h: Float): Int? {
        val top = lines.filter { it.box.centerY() < h * 0.09f && it.box.right > w * 0.75f }
        if (top.isEmpty()) return null
        // 「2,771,256（金貨）」と「2（銀貨）」が 1 つの数字として読まれることがあるため、
        // 1 文字ずつの位置を見て、間のコインのアイコン分の隙間で区切り、いちばん右のかたまりを銀貨の数とする
        val syms = top.flatMap { l -> l.raw.elements.flatMap { it.symbols } }
            .filter { it.boundingBox != null && it.text.isNotBlank() }
            .sortedBy { it.boundingBox!!.left }
        if (syms.isNotEmpty()) {
            val groups = ArrayList<StringBuilder>()
            var prevRight = Int.MIN_VALUE
            for (sy in syms) {
                val b = sy.boundingBox!!
                val ch = sy.text
                val isNum = ch.all { it.isDigit() || it == ',' }
                if (!isNum) { prevRight = Int.MIN_VALUE; continue }
                if (groups.isEmpty() || prevRight == Int.MIN_VALUE || b.left - prevRight > b.height() * 0.8f) groups += StringBuilder()
                groups.last().append(ch)
                prevRight = b.right
            }
            groups.lastOrNull()?.toString()?.replace(",", "")?.toIntOrNull()?.let { return it }
        }
        // 1 文字ずつの位置が取れないときは、桁区切りの規則で切り分ける（「2,771,2562」→ 最後の 3 桁より後ろが銀貨）
        val text = top.sortedBy { it.box.left }.joinToString(" ") { it.text }
        val last = Regex("[0-9][0-9,]*").findAll(text).map { it.value }.lastOrNull() ?: return null
        val parts = last.split(",")
        if (parts.size >= 2 && parts.last().length > 3) return parts.last().substring(3).toIntOrNull()
        return last.replace(",", "").toIntOrNull()
    }

    /** マイホームから退出のダイアログの「退出」ボタン */
    private fun exitDialogButton(lines: List<Line>, w: Float, h: Float): RectF? {
        if (lines.none { it.text.contains("マイホームから退出") || it.text.contains("外に出ますか") }) return null
        val btn = lines.filter { it.text == "退出" && it.box.centerY() > h * 0.7f }.maxByOrNull { it.box.centerY() }
        return if (btn != null) {
            val cx = btn.box.exactCenterX()
            RectF(cx - w * 0.088f, btn.box.top - btn.box.height() * 0.9f, cx + w * 0.088f, btn.box.bottom + btn.box.height() * 0.9f)
        } else RectF(w * 0.503f, h * 0.84f, w * 0.673f, h * 0.92f)
    }

    /** 矩形内で条件に合う画素の割合 */
    private fun ratio(bmp: Bitmap, rect: RectF, pred: (Int, Int, Int) -> Boolean): Float {
        val r = Rect(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
        if (!r.intersect(0, 0, bmp.width, bmp.height) || r.isEmpty) return 0f
        val px = IntArray(r.width() * r.height())
        bmp.getPixels(px, 0, r.width(), r.left, r.top, r.width(), r.height())
        val n = px.count { pred(Color.red(it), Color.green(it), Color.blue(it)) }
        return n.toFloat() / px.size
    }

    /** ⑨⑫ の「真ん中あたり」 */
    private fun center(w: Float, h: Float) = RectF(w * 0.38f, h * 0.35f, w * 0.62f, h * 0.72f)

    /** 採取ガイドの画面判定（②〜⑤） */
    private fun gatherText(lines: List<Line>, bmp: Bitmap, w: Float, h: Float, target: String): Result {

        // 狩り場の入場（3 パターン）
        enterScreen(lines, w, h)?.let { return it }

        // ⑤ 入手方法の選択パネル → いちばん上の行
        lines.firstOrNull { it.text.contains("入手方法を選択") }?.let { heading ->
            val first = lines
                .filter { it.box.top > heading.box.bottom && it.box.left >= heading.box.left - w * 0.02f }
                .minByOrNull { it.box.top }
                ?: return Result("⑤ 入手方法の一覧", "一覧の行を読み取れません", emptyList())
            val lh = first.box.height().toFloat()
            val sameRowRight = lines
                .filter { kotlin.math.abs(it.box.centerY() - first.box.centerY()) < lh && it.box.left >= first.box.left }
                .maxOf { it.box.right }.toFloat()
            val rect = RectF(
                heading.box.left - w * 0.005f,
                first.box.top - lh * 1.2f,
                min(w - 4f, max(sameRowRight + w * 0.02f, heading.box.left + w * 0.39f)),
                first.box.bottom + lh * 1.2f,
            )
            return Result("⑤ 入手方法の一番上を押す", "「${first.text}」", listOf(rect))
        }

        // ④ アイテムの詳細 → 「入手方法」リンク
        lines.firstOrNull { it.text.startsWith("入手方法") }?.let { link ->
            return Result("④ 入手方法を押す", "", listOf(pad(link.box, link.box.height() * 0.5f)))
        }

        // ②③ バッグ画面（右下に「アイテム」タブがある）
        val tabLine = lines
            .filter { it.text.contains("アイテム") && it.box.centerY() > h * 0.85f && it.box.right > w * 0.5f }
            .maxByOrNull { it.box.centerY() }
        if (tabLine != null) {
            val tab = subBox(tabLine, "アイテム")
            if (orangeRatio(bmp, tab) < 0.02f) {
                // ② アイテムタブ未選択 →「アイテム」の文字と上の袋のアイコンだけを光らせる
                val th = tab.height().toFloat()
                val rect = RectF(
                    tab.left - th * 0.3f, tab.top - th * 2.2f,
                    tab.right + th * 0.3f, tab.bottom + th * 0.4f,
                )
                return Result("② アイテムタブを押す", "", listOf(rect))
            }
            if (target.isEmpty()) return Result("③ アイテム一覧", "探すアイテム名が未設定です", emptyList())
            // ③ アイテム一覧から目的のアイテムを探す（一覧は画面の右半分）
            val hit = lines.firstOrNull {
                it.text.contains(target) && it.box.centerX() > w * 0.5f && it.box.centerY() < h * 0.88f
            } ?: return Result("③ アイテム一覧", "「$target」が見つかりません（一覧をスクロールしてください）", emptyList())
            val cw = max(hit.box.width().toFloat(), w * 0.075f)
            val cx = hit.box.exactCenterX()
            val rect = RectF(cx - cw / 2, hit.box.top - h * 0.12f, cx + cw / 2, hit.box.bottom + h * 0.012f)
            return Result("③ 「$target」を押す", "", listOf(rect))
        }

        return Result("待機中", "対象の画面ではありません", emptyList())
    }

    private fun pad(r: Rect, p: Float) = RectF(r.left - p, r.top - p, r.right + p, r.bottom + p)

    /** 選択中のタブはオレンジ色の文字になる（選択中 7.8% / 未選択 0%） */
    private fun orangeRatio(bmp: Bitmap, r: Rect): Float {
        val box = Rect(r)
        if (!box.intersect(0, 0, bmp.width, bmp.height) || box.isEmpty) return 0f
        val px = IntArray(box.width() * box.height())
        bmp.getPixels(px, 0, box.width(), box.left, box.top, box.width(), box.height())
        val o = px.count { val rr = Color.red(it); val g = Color.green(it); val b = Color.blue(it)
            rr > 200 && g in 71..169 && b < 110 }
        return o.toFloat() / px.size
    }
}
