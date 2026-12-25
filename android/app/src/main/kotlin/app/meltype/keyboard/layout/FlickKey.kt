// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.layout

import kotlin.math.abs

enum class FlickDir { LEFT, UP, RIGHT, DOWN }

/** 折れる弾き (12 キー)。左右へ動かしてから、向きを変えて上か下へ動かす。 */
enum class TurnDir { LEFT_UP, RIGHT_UP, LEFT_DOWN, RIGHT_DOWN }

/** 指を離したときに送る [text] (1 文字ずつ送る)。[label] は案内に書く文字。 */
data class FlickOutput(val text: String, val label: String)

/**
 * 弾く・折れる操作で文字を打つキー (12 キー)。
 * [consonant]: 子音のキーなら、その子音。[vowel]: 母音のキーなら、その母音。
 * [tap]・[flicks]: タップ・弾くで送るもの。無い向きでは何も送らない。
 * [turns]: 折れる弾きで送るもの。null なら折れを判定しない (弾いた向きで決める)。
 *   null でなければ、割り当ての無い折れは何も送らない (弾きに読み替えると、折れたつもりの字と違う字が入る)。
 */
data class FlickKey(
    val consonant: Char? = null,
    val vowel: Char? = null,
    val tap: FlickOutput? = null,
    val flicks: Map<FlickDir, FlickOutput> = emptyMap(),
    val turns: Map<TurnDir, FlickOutput>? = null,
) {
    /** [gesture] で指を離したときに送るもの。 */
    fun output(gesture: FlickGesture): FlickOutput? = when (gesture) {
        FlickGesture.Tap -> tap
        is FlickGesture.Flick -> flicks[gesture.dir]
        is FlickGesture.Turn -> turns?.get(gesture.dir)
    }
}

/** 押してから離すまでの指の動き。 */
sealed interface FlickGesture {
    data object Tap : FlickGesture
    data class Flick(val dir: FlickDir) : FlickGesture
    data class Turn(val dir: TurnDir) : FlickGesture

    companion object {
        /**
         * 指の動きを決める。
         * 1. 指の道筋が折れていたら ([turn]。[Flick12.turn] が決める)、折れる弾き。
         * 2. 動いた距離が [tapRadius] 未満ならタップ (押していた時間によらない。長押しで別の字を送るキーは無い)。
         * 3. それ以外は、大きく動いた軸の向きに弾いた。
         * 判定に使うのは離した位置と動いた距離だけで、速さは使わない (速さは人と場面で大きく違い、遅く弾いても弾いたことにしたい)。
         */
        fun classify(dx: Float, dy: Float, tapRadius: Float, turn: TurnDir? = null): FlickGesture {
            if (turn != null) return Turn(turn)
            if (dx * dx + dy * dy < tapRadius * tapRadius) return Tap
            val dir = if (abs(dx) >= abs(dy)) {
                if (dx < 0) FlickDir.LEFT else FlickDir.RIGHT
            } else {
                if (dy < 0) FlickDir.UP else FlickDir.DOWN
            }
            return Flick(dir)
        }
    }
}
