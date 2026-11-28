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
