// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.layout

/**
 * 入力配列。日本語は ROMAJI QWERTY か GODAN (5 段) か FLICK12 (12 キー・ローマ字)、英語は QWERTY。
 * FLICK12_EN は、12 キーを選んだときの英語の配列 (12 キーのまま、句読点のキーなどを英語用にしたもの)、
 * FLICK12_SYM は 12 キーを選んだときの数字・記号のページ (SYMBOLS・SYMBOLS2 の代わり)。
 */
enum class LayoutId {
    ROMAJI, QWERTY, SYMBOLS, SYMBOLS2, GODAN, FLICK12, FLICK12_EN, FLICK12_SYM;

    val isJapanese: Boolean get() = this == ROMAJI || this == GODAN || this == FLICK12
    val isEnglish: Boolean get() = this == QWERTY || this == FLICK12_EN

    /** 指の動きで文字が決まるキー ([KeyAction.Godan]) の配列か。 */
    val isGesture: Boolean get() = this == GODAN || this == FLICK12 || this == FLICK12_EN || this == FLICK12_SYM

    /** 文字の配列か (数字・記号ではない)。空白キーの長押しで言語のメニューを出す。 */
    val isLetters: Boolean get() = isJapanese || isEnglish
}

sealed interface KeyAction {
    /** 押し続けると繰り返すキーか。 */
    val repeats: Boolean get() = false

    /** ローマ字配列の文字キー。[char] は英字の小文字か、- , . のどれか。 */
    data class Romaji(val char: Char) : KeyAction
    /** そのまま入力（英字・数字・記号）。 */
    data class Text(val text: String) : KeyAction
    data object Delete : KeyAction { override val repeats get() = true }
    data object Space : KeyAction
    data object Enter : KeyAction
    data object Shift : KeyAction
    /** 日本語の配列と英語の配列を入れ替える（あa）。 */
    data object Language : KeyAction
    /** 数字・記号の配列へ。絵文字の画面では、開く前の配列 [to] へ戻る。 */
    data class Switch(val to: LayoutId) : KeyAction
    /** 数字・記号から直前の配列へ。 */
    data object Back : KeyAction
    /** 絵文字の画面へ。 */
    data object Emoji : KeyAction
    /**
     * カーソルを [steps] 文字動かす (12 キーの ← →)。空白キーの長押しで動かすのと同じ処理で、
     * 未確定の文字があれば文節を選び始める・区切りを伸び縮みさせる。押し続けると繰り返す。
     */
    data class Arrow(val steps: Int) : KeyAction { override val repeats get() = true }
    /** 5 段・12 キーの文字のキー。押してから離すまでの指の動きで、送る文字が決まる。 */
    data class Godan(val key: GodanKey) : KeyAction
    /** 5 段・12 キーのキーで決まった英字・記号。1 文字ずつ送る。シフトは先頭の 1 文字にかかる。 */
    data class Typed(val text: String) : KeyAction
}

/**
 * [label]: キーに書く文字。絵で出すキーでは空（絵は view が [action] から決める）。
 * [name]: 読み上げに使う、キーごとに決まった日本語の名前。打った文字では変わらない。
 */
data class Key(
    val action: KeyAction,
    val label: String,
    val name: String,
    val col: Float,
    val row: Int,
    val width: Float = 1f,
    val rowSpan: Int = 1,
)

data class KeyboardLayout(val id: LayoutId, val columns: Float, val rows: Int, val keys: List<Key>) {
    /** x は 0..columns、y は 0..rows の座標。キーの範囲は左・上を含み、右・下を含まない。 */
    fun keyAt(x: Float, y: Float): Key? = keys.firstOrNull {
        x >= it.col && x < it.col + it.width && y >= it.row && y < it.row + it.rowSpan
    }
}

/**
 * keyAt が null でも、配列の内側なら同じ行でいちばん近いキーを返す
 * （QWERTY 2 段目の左右の半キー分の余白は「a」「l」の延長になる）。範囲の外は null。
 */
fun KeyboardLayout.nearestKeyAt(x: Float, y: Float): Key? {
    keyAt(x, y)?.let { return it }
    if (x < 0f || x > columns || y < 0f || y > rows) return null
    // 割り当てなしで探す（指が動くたびに呼ばれる）。下の端ちょうどは、いちばん下の行として扱う。
    val row = minOf(y.toInt(), rows - 1)
    var best: Key? = null
    var bestDistance = Float.MAX_VALUE
    for (k in keys) {
        if (row < k.row || row >= k.row + k.rowSpan) continue
        val d = maxOf(k.col - x, x - (k.col + k.width), 0f)
        if (d < bestDistance) { best = k; bestDistance = d }
    }
    return best
}
