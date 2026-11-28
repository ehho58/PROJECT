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

    /** repair: null = 修理モードを変更しない / true = 開始 / false = 終了 */
    class Result(val step: String, val detail: String, val rects: List<RectF>, val repair: Boolean? = null)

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

    /** 文字認識の結果から、いまどの手順の画面かを判定し、光らせる場所を返す（座標はビットマップ座標）。 */
    fun analyzeText(text: Text, bmp: Bitmap, target: String, repair: Boolean, closing: Boolean): Result {
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { l ->
            l.boundingBox?.let { Line(l.text.replace(Regex("\\s"), ""), it, l) }
        }

        // 修理⑫ 修理完了 → 真ん中を光らせて修理モード終了（モードに関係なく判定）
        if (lines.any { it.text.contains("修理、完了") || it.text.contains("修理完了") }) {
            return Result("修理⑫ 修理完了（修理モード終了）", "", listOf(center(w, h)), repair = false)
        }
        // 修理① 道具が壊れた →「キャンセル」を光らせて修理モード開始
        if (lines.any { it.text.contains("クエストに必要なアイテム") }) {
            val cancel = lines.firstOrNull { it.text.contains("キャンセル") }
            val rects = cancel?.let { listOf(pad(subBox(it, "キャンセル"), it.box.height() * 0.6f)) } ?: emptyList()
            return Result("修理① キャンセルを押す", "修理モードを開始しました", rects, repair = true)
        }
        return if (repair) repairText(lines, w, h, closing) else gatherText(lines, bmp, w, h, target)
    }

    /** 修理モード中の画面判定（③④⑥〜⑪） */
    private fun repairText(lines: List<Line>, w: Float, h: Float, closing: Boolean): Result {
        fun find(k: String) = lines.firstOrNull { it.text.contains(k) }
        val bagScreen = lines.any {
            (it.text.contains("アイテム") || it.text.contains("装備")) && it.box.centerY() > h * 0.85f && it.box.right > w * 0.5f
        }

        // ①-1 / ①-2 画面を閉じる段階: アイテムの詳細・バッグ画面では右上の「×」（⑥ の装備枠は光らせない）
        if (closing) {
            val close = RectF(w * 0.94f, h * 0.048f - w * 0.03f, w * 1.0f - 4f, h * 0.048f + w * 0.03f)
            if (lines.any { it.text.startsWith("入手方法") }) return Result("修理①-1 ×で詳細を閉じる", "", listOf(close))
            if (bagScreen) return Result("修理①-2 ×でバッグを閉じる", "", listOf(close))
            return Result("修理モード（画面を閉じる段階）", "フィールドに戻るのを待っています", emptyList())
        }

        // ④ マイホームの詳細 →「即時移動」ボタン（ボタンは幅 39%）
        find("即時移動")?.let { l ->
            val b = subBox(l, "即時移動")
            val cx = b.exactCenterX()
            val rect = RectF(cx - w * 0.195f, b.top - b.height() * 0.9f, cx + w * 0.195f, b.bottom + b.height() * 0.9f)
            return Result("修理④ 即時移動を押す", "", listOf(rect))
        }
        // ⑦ 装備の詳細 →「刻印強化しに行く」
        find("刻印強化しに行")?.let { l ->
            val b = subBox(l, l.text.substring(l.text.indexOf("刻印強化")))
            val rect = RectF(b.left - w * 0.04f, b.top - b.height() * 0.7f, b.right + w * 0.015f, b.bottom + b.height() * 0.7f)
            return Result("修理⑦ 刻印強化しに行くを押す", "", listOf(rect))
        }
        // ⑩ 修理画面 →「全部修理」（左の金額も含める）
        find("全部修理")?.let { l ->
            val b = subBox(l, "全部修理")
            val rect = RectF(b.left - w * 0.08f, b.top - b.height() * 0.6f, b.right + w * 0.015f, b.bottom + b.height() * 0.6f)
            return Result("修理⑩ 全部修理を押す", "", listOf(rect))
        }
        // ⑪ 修理の確認 → 真ん中下の「修理」ボタン（幅 39%）
        if (find("修理しますか") != null) {
            val btn = lines.filter { it.text.endsWith("修理") && it.box.centerY() > h * 0.8f }
                .maxByOrNull { it.box.centerY() }
            val rect = if (btn != null) {
                RectF(w * 0.305f, btn.box.top - btn.box.height() * 0.8f,
                    w * 0.695f, btn.box.bottom + btn.box.height() * 0.8f)
            } else RectF(w * 0.305f, h * 0.888f, w * 0.695f, h * 0.968f)
            return Result("修理⑪ 修理を押す", "", listOf(rect))
        }
        // ⑧ 鍛冶屋との会話（選択肢あり）→「修理」ボタン
        if (find("会話終了") != null) {
            val btn = lines.firstOrNull { it.text == "修理" || (it.text.startsWith("修理") && it.text.length <= 3) }
            val rect = btn?.let {
                val b = subBox(it, "修理")
                RectF(b.left - w * 0.015f, b.top - b.height() * 0.8f, b.left + w * 0.17f, b.bottom + b.height() * 0.8f)
            }
            return Result("修理⑧ 修理を押す", if (rect == null) "「修理」を読み取れません" else "", listOfNotNull(rect))
        }
        // ⑨ 会話（選択肢なし）→ 真ん中
        if (find("会話ログ") != null) {
            return Result("修理⑨ 会話を進める", "", listOf(center(w, h)))
        }
        // ③ 全体マップ → 中央下の家マーク（色で探す。座標は GuideService 側で求める）
        if (find("アルバイト") != null && lines.any { it.text.contains("マップ") && it.box.centerY() > h * 0.85f }) {
            return Result("修理③ 家のマークを押す", "", emptyList())
        }
        // ⑥ バッグ画面 → 左の列の下から 3 つめの装備枠（位置固定）
        if (bagScreen) {
            return Result("修理⑥ 装備枠を押す", "", listOf(RectF(w * 0.061f, h * 0.384f, w * 0.118f, h * 0.476f)))
        }
        return Result("修理モード", "対象の画面ではありません", emptyList())
    }

    /** ⑨⑫ の「真ん中あたり」 */
    private fun center(w: Float, h: Float) = RectF(w * 0.38f, h * 0.35f, w * 0.62f, h * 0.72f)

    /** 採取ガイドの画面判定（②〜⑤） */
    private fun gatherText(lines: List<Line>, bmp: Bitmap, w: Float, h: Float, target: String): Result {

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
