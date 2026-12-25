// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.layout

import kotlin.math.abs

/**
 * 5 段の配列 (Google の Godan キーボードと同じ並び) の、キーの割り当て。
 * 送るのは英字と記号だけで、日本語・英語の判定とかなへの変換は Core が行う。
 */
enum class GodanMode {
    /** 弾くと滑らせるの両方。割り当ては「弾く」と同じ。 */
    BOTH,
    FLICK,
    SLIDE;

    val flicksVowels: Boolean get() = this != SLIDE
    val slides: Boolean get() = this != FLICK
}

enum class FlickDir { LEFT, UP, RIGHT, DOWN }

/** 折れる弾き (12 キー)。左右へ動かしてから、向きを変えて上か下へ動かす。 */
enum class TurnDir { LEFT_UP, RIGHT_UP, LEFT_DOWN, RIGHT_DOWN }

/** 指を離したときに起きること。 */
sealed interface GodanOutput {
    /** [text] を 1 文字ずつ送る。[label] は案内に書く文字。 */
    data class Type(val text: String, val label: String) : GodanOutput
    /** 次の子音のキーを濁音にする (2 回で半濁音、3 回で元に戻す)。 */
    data object Voice : GodanOutput
}

/**
 * 5 段の文字のキー。
 * [consonant]: 子音のキーなら、その子音 (母音のキーへ滑らせたときに母音の前に付ける)。
 * [vowel]: 母音のキーなら、その母音 (子音のキーから滑らせてきたときに付ける)。
 * [tap]・[flicks]・[long]: タップ・弾く・長押しで起きること。無い向きでは何も起きない。
 * [turns]: 折れる弾きで起きること。null なら折れを判定しない (弾いた向きで決める)。
 *   null でなければ、割り当ての無い折れは何も送らない (弾きに読み替えると、折れたつもりの字と違う字が入る)。
 */
data class GodanKey(
    val consonant: Char? = null,
    val vowel: Char? = null,
    val slides: Boolean = false,
    val tap: GodanOutput.Type? = null,
    val voiceTap: Boolean = false,
    val flicks: Map<FlickDir, GodanOutput.Type> = emptyMap(),
    val long: GodanOutput.Type? = null,
    val turns: Map<TurnDir, GodanOutput.Type>? = null,
) {
    val tapOutput: GodanOutput? get() = if (voiceTap) GodanOutput.Voice else tap
}

object Godan {
    /** 案内に書く、かなの名前。かなへの変換ではなく、配列の表の一部 (12 キーのキーに「か」と書くのと同じ)。 */
    private val kana: Map<String, String> = buildMap {
        val rows = listOf(
            "" to "あいうえお", "k" to "かきくけこ", "s" to "さしすせそ", "t" to "たちつてと", "n" to "なにぬねの",
            "h" to "はひふへほ", "m" to "まみむめも", "r" to "らりるれろ", "g" to "がぎぐげご", "z" to "ざじずぜぞ",
            "d" to "だぢづでど", "b" to "ばびぶべぼ", "p" to "ぱぴぷぺぽ",
        )
        for ((c, line) in rows) "aiueo".forEachIndexed { i, v -> put(c + v, line[i].toString()) }
        // yi・ye・wi・wu・we は、Core では い・いぇ・うぃ・う・うぇ になる。
        for ((i, k) in listOf("や", "い", "ゆ", "いぇ", "よ").withIndex()) put("y" + "aiueo"[i], k)
        for ((i, k) in listOf("わ", "うぃ", "う", "うぇ", "を").withIndex()) put("w" + "aiueo"[i], k)
        put("nn", "ん")
    }

    /** 案内に書く文字。表に無いもの (英字・数字・記号) は大文字にして書く。 */
    fun label(text: String): String = kana[text] ?: when (text) {
        "-" -> "ー"
        "," -> "、"
        "." -> "。"
        "?" -> "？"
        "!" -> "！"
        else -> text.uppercase()
    }

    internal fun type(text: String) = GodanOutput.Type(text, label(text))

    /** 子音のキーの並び。列 2・3 の上から。[long] は「弾く」の割り当てで長押しに移した英字 (Godan の上フリック)。 */
    private class Consonant(
        val c: Char, val col: Int, val row: Int, val long: Char?, val vowels: String,
        val slideFlicks: Map<FlickDir, String>,
    )

    private val consonants = listOf(
        // 案 2 (滑らせるだけ) の弾く割り当ては Google の Godan と同じ。ただし次の 2 つを外した。
        // ・K S T N の左: 隣が母音の列で、左へ弾くと母音のキーに届いて滑らせたことになりやすい。
        // ・M の右の ー と R の句読点: 句読点のキー (5 段目の真ん中) に同じものがある。同じ文字への経路を 2 つにしない。
        Consonant('k', 2, 0, 'q', "aiueo", mapOf(FlickDir.UP to "q", FlickDir.RIGHT to "g", FlickDir.DOWN to "2")),
        Consonant('s', 2, 1, 'j', "aiueo", mapOf(FlickDir.UP to "j", FlickDir.RIGHT to "z", FlickDir.DOWN to "5")),
        Consonant('t', 2, 2, 'c', "aiueo", mapOf(FlickDir.UP to "c", FlickDir.RIGHT to "d", FlickDir.DOWN to "8")),
        Consonant('n', 2, 3, null, "aiueo", mapOf(FlickDir.RIGHT to "nn", FlickDir.DOWN to "0")),
        Consonant('h', 3, 0, 'f', "aiueo", mapOf(FlickDir.UP to "f", FlickDir.LEFT to "p", FlickDir.RIGHT to "b", FlickDir.DOWN to "3")),
        Consonant('m', 3, 1, 'l', "aiueo", mapOf(FlickDir.UP to "l", FlickDir.LEFT to "my", FlickDir.DOWN to "6")),
        // や行・わ行は、弾く向きに い段・え段を置かない (yi・ye・wu などはほとんど使わない)。
        Consonant('y', 3, 2, 'x', "uo", mapOf(FlickDir.UP to "x", FlickDir.DOWN to "9")),
        Consonant('r', 3, 3, null, "aiueo", emptyMap()),
        Consonant('w', 3, 4, 'v', "o", mapOf(FlickDir.UP to "v")),
    )

    /** 弾く向きと母音。12 キーのフリックと同じ (左 い・上 う・右 え・下 お)。 */
    internal val vowelOf = mapOf(FlickDir.LEFT to 'i', FlickDir.UP to 'u', FlickDir.RIGHT to 'e', FlickDir.DOWN to 'o')

    /** 列の幅。母音・子音の 3 列を広くする (Google の Godan と同じ比)。 */
    val columnWidths = floatArrayOf(1f, 1.3f, 1.3f, 1.3f, 1f)

    private val layouts: Map<GodanMode, KeyboardLayout> by lazy { GodanMode.entries.associateWith(::build) }

    fun layout(mode: GodanMode): KeyboardLayout = layouts.getValue(mode)

    private fun build(mode: GodanMode): KeyboardLayout {
        val starts = columnWidths.runningFold(0f) { a, w -> a + w }
        val keys = ArrayList<Key>()
        fun add(action: KeyAction, label: String, name: String, col: Int, row: Int, rowSpan: Int = 1) {
            keys.add(Key(action, label, name, starts[col], row, columnWidths[col], rowSpan))
        }
        add(KeyAction.Switch(LayoutId.SYMBOLS), "?123", "記号", 0, 0)
        add(KeyAction.Language, "あa", "かな・英字切り替え", 0, 1, rowSpan = 2)
        add(KeyAction.Shift, "", "シフト", 0, 3, rowSpan = 2)
        // 母音の列。下へ弾くと数字 (Google の Godan と同じ)。どの割り当てでも同じ。
        for ((row, v) in "aiueo".withIndex()) {
            val digit = mapOf('a' to "1", 'i' to "4", 'u' to "7")[v]
            add(KeyAction.Godan(GodanKey(vowel = v, tap = type(v.toString()),
                flicks = if (digit != null) mapOf(FlickDir.DOWN to type(digit)) else emptyMap())),
                v.uppercase(), v.uppercase(), 1, row)
        }
        for (c in consonants) {
            val flicks = if (mode.flicksVowels) {
                vowelOf.filterValues { it in c.vowels }.mapValues { (_, v) -> type("${c.c}$v") }
            } else {
                c.slideFlicks.mapValues { (_, text) -> type(text) }
            }
            val key = GodanKey(
                consonant = c.c, slides = mode.slides, tap = type(c.c.toString()), flicks = flicks,
                long = if (mode.flicksVowels) c.long?.let { type(it.toString()) } else null,
            )
            add(KeyAction.Godan(key), c.c.uppercase(), c.c.uppercase(), c.col, c.row)
        }
        // 5 段目の真ん中。弾くと句読点と長音。弾く割り当てでは、タップで次の子音を濁音にする。
        // 滑らせるだけの割り当てでは、濁音は子音のキーの右 (と H の左) で打つので、タップは読点にする。
        val marks = mapOf(FlickDir.LEFT to type(","), FlickDir.UP to type("-"), FlickDir.RIGHT to type("."), FlickDir.DOWN to type("?"))
        if (mode.flicksVowels) {
            add(KeyAction.Godan(GodanKey(voiceTap = true, flicks = marks)), "゛", "濁点", 2, 4)
        } else {
            add(KeyAction.Godan(GodanKey(tap = type(","), flicks = marks)), "、", "句読点", 2, 4)
        }
        add(KeyAction.Delete, "", "削除", 4, 0)
        add(KeyAction.Space, "", "空白", 4, 1, rowSpan = 2)
        add(KeyAction.Enter, "", "確定", 4, 3, rowSpan = 2)
        return KeyboardLayout(LayoutId.GODAN, starts.last(), 5, keys)
    }

    /**
     * 押したキーで指を離したときに起きること。
     * [voice]: 濁点のキーを押した回数 (0〜2)。子音の k s t h を、1 で g z d b、2 で p (h だけ) にする。
     */
    fun output(key: GodanKey, gesture: GodanGesture, voice: Int): GodanOutput? {
        val base: GodanOutput? = when (gesture) {
            GodanGesture.Tap -> key.tapOutput
            GodanGesture.Hold -> key.long ?: key.tapOutput
            is GodanGesture.Flick -> key.flicks[gesture.dir]
            is GodanGesture.Slide -> key.consonant?.let { type("$it${gesture.vowel}") }
            is GodanGesture.Turn -> key.turns?.get(gesture.dir)
        }
        if (base !is GodanOutput.Type || key.consonant == null || voice == 0 || gesture == GodanGesture.Hold) return base
        val voiced = voiced(key.consonant, voice) ?: return base
        if (base.text.firstOrNull() != key.consonant) return base
        return type(voiced + base.text.drop(1))
    }

    private fun voiced(c: Char, voice: Int): Char? = when (voice) {
        1 -> mapOf('k' to 'g', 's' to 'z', 't' to 'd', 'h' to 'b')[c]
        2 -> if (c == 'h') 'p' else null
        else -> null
    }

    /**
     * 濁点を押した状態のまま [action] のキーを押したとき、濁点を残すか。
     * 濁点は次に打つ子音のためのもの。削除・空白・確定などで取り消す。シフトは「゛ → シフト → K」で Ga を打てるように残す。
     */
    fun keepsVoice(action: KeyAction): Boolean = action == KeyAction.Shift

    /**
     * 滑らせて母音を付けるときの、母音のキーの右の余白 (キーの幅に対する割合)。
     * K S T N の左隣は母音のキーなので、い段のつもりで左へ強く弾くと、指が母音のキーの右の端にかかる。
     * 母音のキーの右から 1/4 の帯で離したときは、滑らせたとみなさない (弾いた向きで決める)。
     * 1/4 は、押したキーの中心から左へおよそ 75dp (外側の画面) 動かさないと届かない距離。
     * 左へ弾く割り当てが無いとき (滑らせるだけ) と、母音の列が隣でないとき (H〜W の列) は競合しないので、母音のキー全体で受ける。
     */
    const val SLIDE_EDGE_MARGIN = 0.25f

    /**
     * (x, y) で指を離したとき、子音のキー [pressed] から滑らせて付ける母音。滑らせていなければ null。
     * x・y は配列の座標 (列・行)。
     */
    fun slideVowel(layout: KeyboardLayout, pressed: GodanKey, x: Float, y: Float): Char? {
        if (!pressed.slides || pressed.consonant == null) return null
        val target = layout.nearestKeyAt(x, y) ?: return null
        val vowel = (target.action as? KeyAction.Godan)?.key?.vowel ?: return null
        val pressedCol = layout.keys.first { (it.action as? KeyAction.Godan)?.key === pressed }.col
        val competesWithLeftFlick = FlickDir.LEFT in pressed.flicks && abs(target.col + target.width - pressedCol) < 0.01f
        if (competesWithLeftFlick && x > target.col + target.width * (1f - SLIDE_EDGE_MARGIN)) return null
        return vowel
    }
}

/** 押してから離すまでの指の動き。 */
sealed interface GodanGesture {
    data object Tap : GodanGesture
    /** 長押し。 */
    data object Hold : GodanGesture
    data class Flick(val dir: FlickDir) : GodanGesture
    data class Slide(val vowel: Char) : GodanGesture
    data class Turn(val dir: TurnDir) : GodanGesture

    companion object {
        /**
         * 指の動きを決める。
         * 0. 指の道筋が折れていたら ([turn]。[Flick12.turn] が決める)、折れる弾き。
         * 1. 子音のキーから母音のキーの上 ([slideVowel]) で離したら、滑らせた。
         * 2. 動いた距離が [tapRadius] 未満なら、押していた時間が [longMs] 以上で長押し、未満でタップ。
         * 3. それ以外は、大きく動いた軸の向きに弾いた。
         * 判定に使うのは離した位置と動いた距離だけで、速さは使わない (速さは人と場面で大きく違い、遅く弾いても弾いたことにしたい)。
         * 長押しの時間が過ぎてから動かしたときも、弾いた・滑らせたほうを取る。長押しは止めたまま離したときだけ。
         */
        fun classify(
            dx: Float, dy: Float, tapRadius: Float, heldMs: Long, longMs: Long, slideVowel: Char?, turn: TurnDir? = null,
        ): GodanGesture {
            if (turn != null) return Turn(turn)
            if (slideVowel != null) return Slide(slideVowel)
            if (dx * dx + dy * dy < tapRadius * tapRadius) return if (heldMs >= longMs) Hold else Tap
            val dir = if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                if (dx < 0) FlickDir.LEFT else FlickDir.RIGHT
            } else {
                if (dy < 0) FlickDir.UP else FlickDir.DOWN
            }
            return Flick(dir)
        }
    }
}
