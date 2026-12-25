// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard

import app.meltype.keyboard.input.ShiftState
import app.meltype.keyboard.input.TouchTracker
import app.meltype.keyboard.layout.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.*

class Flick12Test {
    private val layout = Flick12.layout

    private fun key(name: String): GodanKey = (layout.keys.single { it.name == name }.action as KeyAction.Godan).key

    private fun out(name: String, gesture: GodanGesture): String =
        (Godan.output(key(name), gesture, voice = 0) as? GodanOutput.Type)?.text ?: ""

    private val gestures = listOf(GodanGesture.Tap) + FlickDir.entries.map { GodanGesture.Flick(it) } +
        TurnDir.entries.map { GodanGesture.Turn(it) } + GodanGesture.Hold

    /** オーナーの指定の割り当て。タップ / 左 / 上 / 右 / 下 / 左→上 / 右→上 / 左→下 / 右→下 / 長押し。"" は何も送らない。 */
    @Test fun everyKeyDirectionAndTurnSendsTheSpecifiedLetters() {
        val expected = mapOf(
            "A" to listOf("a", "i", "u", "e", "o", "", "", "1", "", "a"),
            "K" to listOf("k", "ki", "ku", "ke", "ko", "g", "q", "2", "", "k"),
            "S" to listOf("s", "si", "su", "se", "so", "z", "c", "3", "", "s"),
            "T" to listOf("t", "ti", "tu", "te", "to", "d", "", "4", "", "t"),
            "N" to listOf("n", "ni", "nu", "ne", "no", "", "", "5", "", "n"),
            "H" to listOf("h", "hi", "hu", "he", "ho", "b", "p", "6", "", "h"),
            "M" to listOf("m", "mi", "mu", "me", "mo", "", "", "7", "", "m"),
            "Y" to listOf("y", "yi", "yu", "ye", "yo", "j", "x", "8", "", "y"),
            "R" to listOf("r", "ri", "ru", "re", "ro", "l", "", "9", "", "r"),
            "W" to listOf("w", "wi", "wu", "we", "wo", "v", "f", "0", "", "w"),
            "ん" to listOf("nn", "", "", "-", "", "", "", "", "", "nn"),
            "句読点" to listOf(".", ",", "?", "!", "・", "", "", "", "", "."),
        )
        assertEquals(expected, expected.keys.associateWith { name -> gestures.map { out(name, it) } })
    }

    /** 並びは A K S / T N H / M Y R / ん W 。 で、左右の列は 5 段と同じ役割を 4 段に収める。 */
    @Test fun layoutIsThreeByFourWithFunctionColumnsInFourRows() {
        assertEquals(LayoutId.FLICK12, layout.id)
        assertEquals(4, layout.rows)
        assertEquals(Layouts.qwerty.rows, layout.rows)
        assertEquals(5.9f, layout.columns, 0.001f)
        fun names(row: Int) = layout.keys.filter { row in it.row until it.row + it.rowSpan }.sortedBy { it.col }.map { it.name }
        assertEquals(listOf("記号", "A", "K", "S", "削除"), names(0))
        assertEquals(listOf("かな・英字切り替え", "T", "N", "H", "空白"), names(1))
        assertEquals(listOf("シフト", "M", "Y", "R", "空白"), names(2))
        assertEquals(listOf("シフト", "ん", "W", "句読点", "確定"), names(3))
        for (a in layout.keys) for (b in layout.keys) if (a !== b) {
            val overlap = a.col < b.col + b.width - 0.001f && b.col < a.col + a.width - 0.001f &&
                a.row < b.row + b.rowSpan && b.row < a.row + a.rowSpan
            assertFalse(overlap, "${a.name} / ${b.name}")
        }
        for (row in 0 until 4) assertEquals(5.9f, layout.keys.filter { row in it.row until it.row + it.rowSpan }.sumOf { it.width.toDouble() }.toFloat(), 0.001f)
        assertEquals(layout.keys.size, layout.keys.map { it.name }.toSet().size)
        assertEquals(listOf(KeyAction.Delete), layout.keys.map { it.action }.filter { it.repeats })
        assertSame(layout, Layouts.of(LayoutId.FLICK12))
        assertSame(layout, layout.withoutEmoji())
        assertTrue(LayoutId.FLICK12.isJapanese && LayoutId.FLICK12.isLetters && LayoutId.FLICK12.isGesture)
    }

    /** 長押しの英字と、母音のキーへ滑らせる操作は使わない。折れは A と子音のキーだけ (左下のキーと 。 には無い)。 */
    @Test fun noLongPressLettersNoSlidesAndTurnsOnlyOnLetterKeys() {
        for (k in layout.keys.mapNotNull { (it.action as? KeyAction.Godan)?.key }) {
            assertNull(k.long)
            assertFalse(k.slides)
            assertEquals(k.consonant != null || k.vowel != null, k.turns != null)
            assertNull(Godan.slideVowel(layout, k, 1.5f, 0.5f))
        }
    }

    /** 5 段のキーは折れを判定しない (5 段の動作は変えない)。 */
    @Test fun godanKeysHaveNoTurns() {
        for (mode in GodanMode.entries) {
            assertTrue(Godan.layout(mode).keys.mapNotNull { (it.action as? KeyAction.Godan)?.key }.all { it.turns == null })
        }
    }

    // ---- 道筋の判定 ----

    /** タップの半径 (px)。縦向きの外側の画面に近い値。折れの線の長さの下限は、この 0.75 倍。 */
    private val tapRadius = 34f
    private val minLeg = tapRadius * 0.75f

    /** (0, 0) から、[segments] の (向き°, 長さ) の線を順にたどる道筋。向きは画面の座標で 0° = 右・90° = 下・-90° = 上。[step] px ごとに点を置く。 */
    private fun path(vararg segments: Pair<Double, Float>, step: Float = 4f, startY: Float = 0f): Pair<FloatArray, FloatArray> {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        var x = 0f; var y = startY
        xs += x; ys += y
        for ((deg, len) in segments) {
            val n = maxOf(1, (len / step).toInt())
            val dx = (cos(deg * PI / 180) * len / n).toFloat()
            val dy = (sin(deg * PI / 180) * len / n).toFloat()
            repeat(n) { x += dx; y += dy; xs += x; ys += y }
        }
        return xs.toFloatArray() to ys.toFloatArray()
    }

    /** 半径 [r]、[sweep]° の弧。左へ動き出して、上へ曲がる。 */
    private fun arc(r: Float, sweep: Double, points: Int = 30): Pair<FloatArray, FloatArray> {
        val xs = FloatArray(points + 1); val ys = FloatArray(points + 1)
        for (i in 0..points) {
            val t = sweep * PI / 180 * i / points
            xs[i] = (-r * sin(t)).toFloat()
            ys[i] = (-r * (1 - cos(t))).toFloat()
        }
        return xs to ys
    }

    private fun turn(p: Pair<FloatArray, FloatArray>) = Flick12.turn(p.first, p.second, p.first.size, tapRadius)

    private val left = 180.0
    private val right = 0.0
    private val up = -90.0
    private val down = 90.0

    /** 数字は左→下の電話の並び。シフト中も数字のまま。 */
    @Test fun leftDownTurnsSendPhonePadDigits() {
        val digits = listOf("A", "K", "S", "T", "N", "H", "M", "Y", "R", "W").joinToString("") { out(it, GodanGesture.Turn(TurnDir.LEFT_DOWN)) }
        assertEquals("1234567890", digits)
        assertEquals("0", ShiftState.Once(0).applyToStroke(out("W", GodanGesture.Turn(TurnDir.LEFT_DOWN))))
        assertEquals("0", ShiftState.Locked.applyToStroke(out("W", GodanGesture.Turn(TurnDir.LEFT_DOWN))))
    }

    @Test fun clearTurnsAreTurns() {
        assertEquals(TurnDir.LEFT_UP, turn(path(left to 60f, up to 60f)))
        assertEquals(TurnDir.RIGHT_UP, turn(path(right to 60f, up to 60f)))
        assertEquals(TurnDir.LEFT_DOWN, turn(path(left to 60f, down to 60f)))
        assertEquals(TurnDir.RIGHT_DOWN, turn(path(right to 60f, down to 60f)))
        // 下の段のキー。下の線はキーボードの外 (画面の下端の近く) まで行く。
        assertEquals(TurnDir.LEFT_DOWN, turn(path(left to 50f, down to 120f, startY = 2000f)))
        // 上へ動かすあいだに、指が少し外へ流れる。
        assertEquals(TurnDir.LEFT_UP, turn(path(left to 60f, -110.0 to 60f)))
        // 上の段のキー。上の線はキーボードの外 (y が負) まで行く。
        assertEquals(TurnDir.LEFT_UP, turn(path(left to 50f, up to 120f, startY = 20f)))
    }

    @Test fun straightCurvedDiagonalAndOvershootFlicksAreNotTurns() {
        for (dir in listOf(left, right, up, down)) assertNull(turn(path(dir to 80f)), "straight $dir")
        // 斜めに弾く (左上・右上・左下・右下 45°)。
        for (deg in listOf(-135.0, -45.0, 135.0, 45.0)) assertNull(turn(path(deg to 90f)), "diagonal $deg")
        // 左へ弾きながら下へ曲がる・下へ弾きながら左へ曲がる (20°)。
        assertNull(turn(path(left to 40f, 160.0 to 40f)))
        assertNull(turn(path(down to 40f, 110.0 to 40f)))
        // 少し曲がった弾き (左へ弾きながら 20° 上へ逸れる)。
        assertNull(turn(path(left to 40f, -160.0 to 40f)))
        // 弧を描いて向きが 60° 変わる。上へ向かう前に終わるので、折れではない。
        assertNull(turn(arc(60f, 60.0)))
        // 行き過ぎて少し戻った。
        assertNull(turn(path(left to 80f, right to 15f)))
        assertNull(turn(path(left to 80f, -20.0 to 15f)))
    }

    /** 角が丸くても、左へ動いてから上へ向かったら折れ (4 分の 1 円の弧)。 */
    @Test fun roundedTurnIsATurn() {
        assertEquals(TurnDir.LEFT_UP, turn(arc(60f, 90.0)))
    }

    @Test fun movingBackDownAfterTheTurnCancelsIt() {
        val back = path(left to 60f, up to 60f, down to 60f)
        assertNull(turn(back))
        assertNull(turn(path(left to 60f, down to 60f, up to 60f)))
        // 元の弾き (左) に戻る。
        val (xs, ys) = back
        assertEquals(GodanGesture.Flick(FlickDir.LEFT),
            GodanGesture.classify(xs.last(), ys.last(), tapRadius, heldMs = 200, longMs = 400, slideVowel = null, turn = turn(back)))
    }

    @Test fun shortFastAndSparseTurnsAreKept() {
        // 線の長さが下限をわずかに越える短い折れ。
        assertEquals(TurnDir.LEFT_UP, turn(path(left to minLeg + 4f, up to minLeg + 4f)))
        assertNull(turn(path(left to minLeg - 5f, up to minLeg + 20f)))
        assertNull(turn(path(left to minLeg + 20f, up to minLeg - 5f)))
        // 速い折れ。点が少ない (押した位置・角・離した位置の 3 点だけ)。
        assertEquals(TurnDir.RIGHT_UP, Flick12.turn(floatArrayOf(0f, 50f, 52f), floatArrayOf(0f, 2f, -48f), 3, tapRadius))
        // 点の間隔によらず同じ結果。
        for (step in listOf(1f, 4f, 15f, 40f)) assertEquals(TurnDir.LEFT_UP, turn(path(left to 60f, up to 60f, step = step)), "step $step")
        // 2 点 (押した位置と離した位置) だけなら、道筋が分からないので折れにしない。
        assertNull(Flick12.turn(floatArrayOf(0f, -50f), floatArrayOf(0f, -50f), 2, tapRadius))
    }

    /** 2 本の指の速打ち。次の指が触れると、前の指の押下はそこまでの道筋で完了する (折れが残る)。 */
    @Test fun secondFingerCompletesTheFirstTurnWithItsPathSoFar() {
        val t = TouchTracker()
        val (xs, ys) = path(left to 50f, up to 50f, step = 10f)
        t.down(0, 100f + xs[0], 100f + ys[0], fresh = true)
        for (i in 1 until xs.size) assertTrue(t.move(0, 100f + xs[i], 100f + ys[i]))
        assertEquals(TouchTracker.Outcome.COMPLETE_THEN_START, t.down(1, 300f, 100f, fresh = false))
        assertEquals(100f + xs.last(), t.completeX)
        assertEquals(TurnDir.LEFT_UP, Flick12.turn(xs, ys, xs.size, tapRadius))
        // 後の指の道筋は前の指と別。触れたばかりで点が 1 つなので、まだ折れではない。
        assertNull(Flick12.turn(floatArrayOf(300f), floatArrayOf(100f), 1, tapRadius))
    }

    /** シフトは折れで送る子音にも効く。1 回のシフトは先頭の 1 字、固定は全部。 */
    @Test fun shiftAppliesToTurnAndFlickOutput() {
        val g = out("K", GodanGesture.Turn(TurnDir.LEFT_UP))
        assertEquals("G", ShiftState.Once(0).applyToStroke(g))
        assertEquals("Ki", ShiftState.Once(0).applyToStroke(out("K", GodanGesture.Flick(FlickDir.LEFT))))
        assertEquals("KI", ShiftState.Locked.applyToStroke(out("K", GodanGesture.Flick(FlickDir.LEFT))))
        assertEquals("ki", ShiftState.Off.applyToStroke(out("K", GodanGesture.Flick(FlickDir.LEFT))))
    }

    @Test fun guideLabelsShowKanaOrLetters() {
        assertEquals("ん", Godan.label("nn"))
        assertEquals("・", Godan.label("・"))
        assertEquals("G", Godan.label("g"))
        assertEquals("き", Godan.label("ki"))
    }
}
