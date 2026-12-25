// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.layout

import kotlin.math.abs
import kotlin.math.hypot

/**
 * 12 キー (ローマ字) の配列。子音のキーを 12 キーのフリックと同じ向きに弾いて、い段〜お段を打つ。
 * 送るのは英字・数字・記号だけで、日本語・英語の判定とかなへの変換は Core が行う。
 *
 * 濁音・半濁音は、子音のキーで折れる弾き (左→上・右→上) をして、子音だけを送る。続けて母音を A のキーで打つ。
 * 濁点のキーを先に押す方式は、押した後に打つキーで結果が変わり、直感的でないので使わない。
 * 数字は、左→下の折れで送る。割り当ては電話の数字の並び (A K S が 1 2 3、W が 0)。右→下は割り当てない。
 * ん は N を 2 回か、続く子音で打つ (Core のローマ字の扱いのまま)。
 */
object Flick12 {
    /**
     * 子音のキーの並び (列 1〜3・行 0〜3)。[leftUp]・[rightUp] は折れで送る子音 (null は割り当てなし)、[digit] は左→下で送る数字。
     */
    private class Consonant(val c: Char, val col: Int, val row: Int, val leftUp: Char?, val rightUp: Char?, val digit: Char)

    private val consonants = listOf(
        Consonant('k', 2, 0, 'g', 'q', '2'),
        Consonant('s', 3, 0, 'z', 'c', '3'),
        Consonant('t', 1, 1, 'd', null, '4'),
        Consonant('n', 2, 1, null, null, '5'),
        Consonant('h', 3, 1, 'b', 'p', '6'),
        Consonant('m', 1, 2, null, null, '7'),
        Consonant('y', 2, 2, 'j', 'x', '8'),
        Consonant('r', 3, 2, 'l', null, '9'),
        Consonant('w', 2, 3, 'v', 'f', '0'),
    )

    /** 弾く向きと母音。12 キーのフリックと同じ (左 い・上 う・右 え・下 お)。 */
    internal val vowelOf = mapOf(FlickDir.LEFT to 'i', FlickDir.UP to 'u', FlickDir.RIGHT to 'e', FlickDir.DOWN to 'o')

    /** 列の幅。左右の列 (機能のキー) より、文字の 3 列を広くする。 */
    private val columnWidths = floatArrayOf(1f, 1.3f, 1.3f, 1.3f, 1f)

    /** 案内に書く、かなの名前。かなへの変換ではなく、配列の表の一部 (キーに「か」と書くのと同じ)。 */
    private val kana: Map<String, String> = buildMap {
        val rows = listOf(
            "" to "あいうえお", "k" to "かきくけこ", "s" to "さしすせそ", "t" to "たちつてと", "n" to "なにぬねの",
            "h" to "はひふへほ", "m" to "まみむめも", "r" to "らりるれろ",
        )
        for ((c, line) in rows) "aiueo".forEachIndexed { i, v -> put(c + v, line[i].toString()) }
        // yi・ye・wi・wu・we は、Core では い・いぇ・うぃ・う・うぇ になる。
        for ((i, k) in listOf("や", "い", "ゆ", "いぇ", "よ").withIndex()) put("y" + "aiueo"[i], k)
        for ((i, k) in listOf("わ", "うぃ", "う", "うぇ", "を").withIndex()) put("w" + "aiueo"[i], k)
    }

    /** 日本語のときに案内に書く文字。表に無いもの (子音だけ・数字・記号) は、送るとおりに書く。句読点は Core が入れる全角の字で書く。 */
    fun label(text: String): String = kana[text] ?: when (text) {
        "-" -> "ー"
        "," -> "、"
        "." -> "。"
        "?" -> "？"
        "!" -> "！"
        else -> text
    }

    /**
     * 絵文字のキーで絵文字の画面を開けるか。12 キーを選んだときは、絵文字の設定がオフでも開ける
     * (12 キーには絵文字のキーを常に置く。12 キーを選ぶと、どのページも 12 キーの形になる)。
     */
    fun emojiAvailable(emojiSetting: Boolean, japaneseLayout: LayoutId): Boolean = emojiSetting || japaneseLayout == LayoutId.FLICK12

    private val layouts = HashMap<Boolean, KeyboardLayout>()

    /**
     * [english]: Core が英数のときの配列。送る英字・数字は日本語のときと同じで、句読点のキーだけ英語用にし、案内を英字で書く。
     * 絵文字のキーは、絵文字の設定がオフでも置く (オーナーの指定。12 キーの左の列の 1 つとして決めた並び)。
     */
    fun layout(english: Boolean): KeyboardLayout = layouts.getOrPut(english) { build(english) }

    private fun build(english: Boolean): KeyboardLayout {
        val widths = columnWidths
        val starts = widths.runningFold(0f) { a, w -> a + w }
        val keys = ArrayList<Key>()
        fun add(action: KeyAction, label: String, name: String, col: Int, row: Int, rowSpan: Int = 1) {
            keys.add(Key(action, label, name, starts[col], row, widths[col], rowSpan))
        }
        // 英語のときは、案内とキーに送る英字をそのまま書く (かなで書くと、かなが入るように見える)。
        // 日本語でも、かなにならない英字 (折れの g など) は送るとおり小文字で書く (オーナーの指定。キーの字も小文字)。
        fun type(text: String) = FlickOutput(text, if (english) text else label(text))
        fun vowels(prefix: String) = vowelOf.mapValues { (_, v) -> type("$prefix$v") }
        // A のキーは、案内も送る英字で書く (オーナーの指定「い う え お をひらがなで表記しない」)。
        // 子音のキーの案内 (き く け こ) は、子音と母音を合わせた結果をかなで見せる。
        fun letter(text: String) = FlickOutput(text, text)
        // 英語モードのキーには今のモードの字を書き (view が切り替わる先の字を小さく添える)、名前は押すと切り替わる先を読み上げる。
        add(KeyAction.Language, if (english) "a" else "あ", if (english) "日本語モードに切り替え" else "英語モードに切り替え", 0, 0)
        add(KeyAction.Arrow(-1), "←", "カーソルを左へ", 0, 1)
        add(KeyAction.Emoji, "", "絵文字", 0, 2)
        add(KeyAction.Switch(LayoutId.SYMBOLS), "?123", "記号", 0, 3)
        // A の折れは左→下の 1 だけ。左→上・右→上は割り当てなしで、何も送らない。
        add(KeyAction.Flick(FlickKey(vowel = 'a', tap = letter("a"), flicks = vowelOf.mapValues { (_, v) -> letter(v.toString()) },
            turns = mapOf(TurnDir.LEFT_DOWN to letter("1")))),
            "a", "A", 1, 0)
        for (c in consonants) {
            val turns = buildMap {
                c.leftUp?.let { put(TurnDir.LEFT_UP, type(it.toString())) }
                c.rightUp?.let { put(TurnDir.RIGHT_UP, type(it.toString())) }
                put(TurnDir.LEFT_DOWN, type(c.digit.toString()))
            }
            val key = FlickKey(consonant = c.c, tap = type(c.c.toString()), flicks = vowels(c.c.toString()), turns = turns)
            add(KeyAction.Flick(key), c.c.toString(), c.c.uppercase(), c.col, c.row)
        }
        // 12 キーの濁点の位置。濁音は折れで打つので、シフトを置く。
        add(KeyAction.Shift, "", "シフト", 1, 3)
        // 日本語は 。 、 ？ ！ ー、英語は . , ? ! '。・ と英語の - は数字・記号のページで打つ。
        val marks = mapOf(FlickDir.LEFT to type(","), FlickDir.UP to type("?"), FlickDir.RIGHT to type("!"), FlickDir.DOWN to type(if (english) "'" else "-"))
        add(KeyAction.Flick(FlickKey(tap = type("."), flicks = marks)), if (english) "." else "。", "句読点", 3, 3)
        add(KeyAction.Delete, "", "削除", 4, 0)
        add(KeyAction.Arrow(1), "→", "カーソルを右へ", 4, 1)
        add(KeyAction.Space, "", "空白", 4, 2)
        add(KeyAction.Enter, "", "確定", 4, 3)
        return KeyboardLayout(if (english) LayoutId.FLICK12_EN else LayoutId.FLICK12, starts.last(), 4, keys)
    }

    private val symbolLayouts = HashMap<Boolean, KeyboardLayout>()

    /**
     * 12 キーの数字・記号のページ (オーナーの指定で、12 キーを選んだら QWERTY 型のページを出さない)。
     * 数字のキーをタップで数字、左・上・右・下に弾いて記号。左右の列は文字のページと同じ並びにし、記号のキーの位置に戻るキーを置く。
     * 記号は QWERTY 型の 2 ページ (SYMBOLS・SYMBOLS2) にあったものをすべて置き、・ を足す (顔文字の ^^ は置かない)。
     * 似た記号を同じキーに集める (括弧・計算・通貨など)。日本語のときに Core が [ ] を 「 」 にするので、「 」 も [ ] も直接置く。
     */
    fun symbols(english: Boolean): KeyboardLayout = symbolLayouts.getOrPut(english) { buildSymbols(english) }

    private fun buildSymbols(english: Boolean): KeyboardLayout {
        val widths = columnWidths
        val starts = widths.runningFold(0f) { a, w -> a + w }
        val keys = ArrayList<Key>()
        fun add(action: KeyAction, label: String, name: String, col: Int, row: Int, rowSpan: Int = 1) {
            keys.add(Key(action, label, name, starts[col], row, widths[col], rowSpan))
        }
        fun type(text: String) = FlickOutput(text, text)
        // 句読点のキーは、日本語のときは文字のページと同じく、Core が入れる全角の字 (。、？！ー) で書く。
        fun mark(text: String) = FlickOutput(text, if (english) text else label(text))
        // 弾く向きの順は 左・上・右・下。null はその向きに割り当てない。
        fun symbol(tap: String, col: Int, row: Int, vararg marks: String?) {
            val flicks = listOf(FlickDir.LEFT, FlickDir.UP, FlickDir.RIGHT, FlickDir.DOWN).zip(marks.toList())
                .mapNotNull { (d, m) -> m?.let { d to type(it) } }.toMap()
            add(KeyAction.Flick(FlickKey(tap = type(tap), flicks = flicks)), tap, tap, col, row)
        }
        add(KeyAction.Language, if (english) "a" else "あ", if (english) "日本語モードに切り替え" else "英語モードに切り替え", 0, 0)
        add(KeyAction.Arrow(-1), "←", "カーソルを左へ", 0, 1)
        add(KeyAction.Emoji, "", "絵文字", 0, 2)
        add(KeyAction.Back, if (english) "abc" else "あいう", "前の配列に戻る", 0, 3)
        symbol("1", 1, 0, "!", "?", "@", "&")
        symbol("2", 2, 0, "¥", "$", "€", "%")
        symbol("3", 3, 0, "^", "~", "`", "|")
        symbol("4", 1, 1, "+", "-", "=", "_")
        symbol("5", 2, 1, "/", "\\", "・", "•")
        symbol("6", 3, 1, "<", ">", ":", ";")
        symbol("7", 1, 2, "(", ")", "[", "]")
        symbol("8", 2, 2, "「", "」", "{", "}")
        symbol("9", 3, 2, "\"", "'", null, null)
        symbol("*", 1, 3, "#", null, null, null)
        symbol("0", 2, 3, null, null, null, null)
        // 文字のページの句読点のキーと同じ。
        val marks = mapOf(FlickDir.LEFT to mark(","), FlickDir.UP to mark("?"), FlickDir.RIGHT to mark("!"), FlickDir.DOWN to mark(if (english) "'" else "-"))
        add(KeyAction.Flick(FlickKey(tap = mark("."), flicks = marks)), if (english) "." else "。", "句読点", 3, 3)
        add(KeyAction.Delete, "", "削除", 4, 0)
        add(KeyAction.Arrow(1), "→", "カーソルを右へ", 4, 1)
        add(KeyAction.Space, "", "空白", 4, 2)
        add(KeyAction.Enter, "", "確定", 4, 3)
        return KeyboardLayout(LayoutId.FLICK12_SYM, starts.last(), 4, keys)
    }

    /**
     * 折れの 2 本の線の、向きの許容。左右の線は水平から、上下の線は垂直から、この角度まで。
     * まっすぐの弾きは 2 本の線が同じ向きなので、水平にも垂直にも 35° 以内にはならず、どの向きでも折れにならない
     * (斜め上 45° も)。指で引く線は 20°〜25° 傾くことがよくあるので、それより広くする。
     */
    private const val LEG_TOLERANCE_TAN = 0.700f // tan 35°

    /**
     * 2 本の線の間の曲がり角の下限の cos (38°)。向きの許容 (35°) だけでは、曲がり角 20° (90° − 35° − 35°) でも折れになり、
     * 斜め 45° に弾いて 30° 曲がった線の 9 割以上が折れになった (レビューの計測と境目の表)。
     * 丸く 90° 曲げた折れは、角から両端への線の間が 45° で、点がまばらだったり揺れたりすると、それより狭く測れる。
     * レビューの案の 42° では、点の間隔 20px の丸い 90° の折れを 15% 取りこぼした。38° では 3% 以下で、30° 曲がった線は 1% 未満になる。
     * 2 本の線を互いに近づく向きに 25° ずつ傾けた折れ (曲がり角 40°) は、点の間隔によって 1〜9 割を取りこぼす。20° ずつ (50°) までは取る。
     */
    private const val MIN_BEND_COS = 0.788f // cos 38°

    /**
     * 上下の線の長さの下限の、左右の線に対する割合。左へ長く弾いて、離すときに上 (下) へ 12dp ほどずれた線は、
     * 上下の線が下限 (タップの半径の 0.75 倍) を超えて折れになった (レビューの計測で 86%)。
     * 折れの 2 本の線は、ふつう 0.5〜1.5 倍の長さなので、0.3 倍ならふつうの折れは取りこぼさない。
     */
    private const val MIN_SECOND_LEG_RATIO = 0.30f

    /**
     * 折れの 2 本の線の長さの下限の、タップの半径 (タップと弾きを分ける距離。キーの幅と高さの短いほうの 1/4) に対する割合。
     * 指の角は丸くなり、角から測った線はその分短くなる。タップの半径ちょうどにすると、
     * 半径の 1.2 倍の短い折れの 2〜3 割を取りこぼした (計測)。0.75 にして、短い折れを取る。
     * 弾いて離すときに指が横へずれるのは、ふつう数 dp で、0.75 倍 (縦向きで約 10dp) には届かない。
     */
    private const val MIN_LEG_RATIO = 0.75f

    /**
     * 押してから離すまでの指の道筋 (xs・ys の先頭 [n] 個。先頭が押した位置) が、折れているか。
     * 離した位置だけでは「左上へ斜めに弾いた」と区別できないので、道筋で決める。速さは使わず、点の間隔にもよらない
     * (機種と速さで点の数が変わっても、同じ形なら同じ結果にする)。
     *
     * 1. 押した位置と離した位置を結ぶ線から、いちばん離れた点を角とする。
     * 2. 押した位置 → 角 (左右の線) が水平に近く、角 → 離した位置 (上下の線) が垂直に近く、
     *    どちらもタップの半径 [tapRadius] の 0.75 倍以上で、上下の線が左右の線の 0.3 倍以上、2 本の間の曲がり角が 38° 以上なら折れ。
     *    上への折れと下への折れ (数字) は、同じ条件で決める。
     * 折れた後に指を元の高さへ戻すと、角がいちばん上 (下) の点に移って左右の線が斜めになるので、折れでなくなる (元の弾きに戻る)。
     */
    fun turn(xs: FloatArray, ys: FloatArray, n: Int, tapRadius: Float): TurnDir? {
        if (n < 3) return null
        val minLeg = tapRadius * MIN_LEG_RATIO
        val x0 = xs[0]
        val y0 = ys[0]
        val ex = xs[n - 1] - x0
        val ey = ys[n - 1] - y0
        val chord = hypot(ex, ey)
        var corner = -1
        var best = 0f
        for (i in 1 until n - 1) {
            val px = xs[i] - x0
            val py = ys[i] - y0
            val d = if (chord > 0f) abs(px * ey - py * ex) / chord else hypot(px, py)
            if (d > best) { best = d; corner = i }
        }
        if (corner < 0) return null
        val ax = xs[corner] - x0
        val ay = ys[corner] - y0
        val bx = ex - ax
        val by = ey - ay
        val a = hypot(ax, ay)
        val b = hypot(bx, by)
        if (a < minLeg || b < minLeg || b < a * MIN_SECOND_LEG_RATIO) return null
        if (ax * bx + ay * by > a * b * MIN_BEND_COS) return null
        if (abs(ay) > abs(ax) * LEG_TOLERANCE_TAN) return null
        if (abs(bx) > abs(by) * LEG_TOLERANCE_TAN) return null
        // 画面の y は下向きが正。上への線は by が負。
        return when {
            ax < 0f && by < 0f -> TurnDir.LEFT_UP
            by < 0f -> TurnDir.RIGHT_UP
            ax < 0f -> TurnDir.LEFT_DOWN
            else -> TurnDir.RIGHT_DOWN
        }
    }
}
