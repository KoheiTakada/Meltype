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
    private val layout = Flick12.layout(english = false)
    private val english = Flick12.layout(english = true)

    private fun key(name: String, l: KeyboardLayout = layout): FlickKey = (l.keys.single { it.name == name }.action as KeyAction.Flick).key

    private fun out(name: String, gesture: FlickGesture, l: KeyboardLayout = layout): String =
        key(name, l).output(gesture)?.text ?: ""

    private val gestures = listOf(FlickGesture.Tap) + FlickDir.entries.map { FlickGesture.Flick(it) } +
        TurnDir.entries.map { FlickGesture.Turn(it) }

    /** オーナーの指定の割り当て。タップ / 左 / 上 / 右 / 下 / 左→上 / 右→上 / 左→下 / 右→下。"" は何も送らない。 */
    @Test fun everyKeyDirectionAndTurnSendsTheSpecifiedLetters() {
        val expected = mapOf(
            "A" to listOf("a", "i", "u", "e", "o", "", "", "1", ""),
            "K" to listOf("k", "ki", "ku", "ke", "ko", "g", "q", "2", ""),
            "S" to listOf("s", "si", "su", "se", "so", "z", "c", "3", ""),
            "T" to listOf("t", "ti", "tu", "te", "to", "d", "", "4", ""),
            "N" to listOf("n", "ni", "nu", "ne", "no", "", "", "5", ""),
            "H" to listOf("h", "hi", "hu", "he", "ho", "b", "p", "6", ""),
            "M" to listOf("m", "mi", "mu", "me", "mo", "", "", "7", ""),
            "Y" to listOf("y", "yi", "yu", "ye", "yo", "j", "x", "8", ""),
            "R" to listOf("r", "ri", "ru", "re", "ro", "l", "", "9", ""),
            "W" to listOf("w", "wi", "wu", "we", "wo", "v", "f", "0", ""),
            "句読点" to listOf(".", ",", "?", "!", "-", "", "", "", ""),
        )
        assertEquals(expected, expected.keys.associateWith { name -> gestures.map { out(name, it) } })
        // 英語モードでも、送る英字と数字は同じ。句読点のキーの下だけ ' にする。
        val inEnglish = expected + ("句読点" to listOf(".", ",", "?", "!", "'", "", "", "", ""))
        assertEquals(inEnglish, inEnglish.keys.associateWith { name -> gestures.map { out(name, it, english) } })
    }

    private fun names(l: KeyboardLayout, row: Int) = l.keys.filter { row in it.row until it.row + it.rowSpan }.sortedBy { it.col }.map { it.name }

    /** オーナーの指定の並び。左の列は 英語 / ← / 絵文字 / 記号、右の列は 削除 / → / 空白 / 確定。 */
    @Test fun layoutIsThreeByFourWithFunctionColumnsInFourRows() {
        assertEquals(listOf("英語モードに切り替え", "A", "K", "S", "削除"), names(layout, 0))
        assertEquals(listOf("カーソルを左へ", "T", "N", "H", "カーソルを右へ"), names(layout, 1))
        assertEquals(listOf("絵文字", "M", "Y", "R", "空白"), names(layout, 2))
        assertEquals(listOf("記号", "シフト", "W", "句読点", "確定"), names(layout, 3))
        assertEquals("日本語モードに切り替え", names(english, 0).first())
        assertEquals(listOf(KeyAction.Arrow(-1), KeyAction.Arrow(1)), layout.keys.map { it.action }.filterIsInstance<KeyAction.Arrow>())
        assertEquals(LayoutId.FLICK12, layout.id)
        assertEquals(LayoutId.FLICK12_EN, english.id)
        assertSame(layout, Layouts.of(LayoutId.FLICK12))
        assertSame(english, Layouts.of(LayoutId.FLICK12_EN))
        assertTrue(LayoutId.FLICK12.isJapanese && LayoutId.FLICK12.isLetters && LayoutId.FLICK12.isGesture)
        assertTrue(LayoutId.FLICK12_EN.isEnglish && LayoutId.FLICK12_EN.isLetters && LayoutId.FLICK12_EN.isGesture)
    }

    /** 高さは QWERTY と同じ 4 段で、どこを押してもキーがある。 */
    @Test fun everyVariantFillsFourRowsWithoutOverlap() {
        for (l in listOf(layout, english, symbols, Flick12.symbols(english = true))) {
            assertEquals(Layouts.qwerty.rows, l.rows)
            assertEquals(5.9f, l.columns, 0.001f)
            for (a in l.keys) for (b in l.keys) if (a !== b) {
                val overlap = a.col < b.col + b.width - 0.001f && b.col < a.col + a.width - 0.001f &&
                    a.row < b.row + b.rowSpan && b.row < a.row + a.rowSpan
                assertFalse(overlap, "${a.name} / ${b.name}")
            }
            for (row in 0 until 4) assertEquals(5.9f, l.keys.filter { row in it.row until it.row + it.rowSpan }.sumOf { it.width.toDouble() }.toFloat(), 0.001f)
            assertEquals(l.keys.size, l.keys.map { it.name }.toSet().size)
            assertEquals(setOf(KeyAction.Delete, KeyAction.Arrow(-1), KeyAction.Arrow(1)), l.keys.map { it.action }.filter { it.repeats }.toSet())
        }
    }

    /** 12 キーでは、絵文字の設定がオフでも、どのページにも絵文字のキーがあり、絵文字の画面を開ける。ほかの配列は設定のまま。 */
    @Test fun twelveKeysAlwaysOfferEmoji() {
        for (l in listOf(layout, english, symbols, Flick12.symbols(english = true))) {
            assertEquals(1, l.keys.count { it.action == KeyAction.Emoji }, l.id.name)
        }
        assertTrue(Flick12.emojiAvailable(emojiSetting = false, japaneseLayout = LayoutId.FLICK12))
        assertFalse(Flick12.emojiAvailable(emojiSetting = false, japaneseLayout = LayoutId.ROMAJI))
        assertTrue(Flick12.emojiAvailable(emojiSetting = true, japaneseLayout = LayoutId.ROMAJI))
    }

    /** 12 キーでは、Core が英数のときも、パスワード・メールの欄でも、数字・記号のページでも 12 キーのまま (QWERTY 型を出さない)。 */
    @Test fun twelveKeysNeverShowQwertyPages() {
        val nav = LayoutNavigator()
        nav.japaneseLetters = LayoutId.FLICK12
        nav.englishLetters = LayoutId.FLICK12_EN
        assertEquals(LayoutId.FLICK12, nav.current)
        nav.switchTo(LayoutId.SYMBOLS)
        assertEquals(LayoutId.FLICK12_SYM, nav.current)
        nav.back()
        assertEquals(LayoutId.FLICK12, nav.current)
        nav.japanese = false
        assertEquals(LayoutId.FLICK12_EN, nav.current)
        nav.switchTo(LayoutId.SYMBOLS)
        assertEquals(LayoutId.FLICK12_SYM, nav.current)
        nav.back()
        assertEquals(LayoutId.FLICK12_EN, nav.current)
        // QWERTY (ローマ字) は、英数のときと記号のページは今までどおり。
        nav.japaneseLetters = LayoutId.ROMAJI
        nav.englishLetters = LayoutId.QWERTY
        assertEquals(LayoutId.QWERTY, nav.current)
        nav.switchTo(LayoutId.SYMBOLS)
        assertEquals(LayoutId.SYMBOLS, nav.current)
        nav.back()
        assertEquals(LayoutId.QWERTY, nav.current)
    }

    private val symbols = Flick12.symbols(english = false)

    /** 数字・記号のページの割り当て。タップ / 左 / 上 / 右 / 下。 */
    @Test fun symbolPageSendsDigitsAndSymbols() {
        val expected = mapOf(
            "1" to "1!?@&", "2" to "2¥$€%", "3" to "3^~`|", "4" to "4+-=_", "5" to "5/\\・•",
            "6" to "6<>:;", "7" to "7()[]", "8" to "8「」{}", "9" to "9\"'", "*" to "*#", "0" to "0", "句読点" to ".,?!-",
        )
        val directions = listOf(FlickGesture.Tap) + FlickDir.entries.map { FlickGesture.Flick(it) }
        assertEquals(expected, expected.keys.associateWith { name -> directions.joinToString("") { out(name, it, symbols) } })
        assertEquals("'", out("句読点", FlickGesture.Flick(FlickDir.DOWN), Flick12.symbols(english = true)))
        // QWERTY 型の 2 ページにあった記号は、顔文字の ^^ のほかはすべて打てる。
        val sent = symbols.keys.mapNotNull { (it.action as? KeyAction.Flick)?.key }
            .flatMap { k -> directions.mapNotNull { k.output(it)?.text } }.toSet()
        val old = listOf(Layouts.symbols, Layouts.symbols2).flatMap { it.keys }.mapNotNull { (it.action as? KeyAction.Text)?.text } - "^^"
        // 日本語のときは . , を送れば Core が 。、 にする。
        assertEquals(emptyList(), old.map { it.replace("。", ".").replace("、", ",") }.filter { it !in sent })
        assertEquals(listOf("英語モードに切り替え", "1", "2", "3", "削除"), names(symbols, 0))
        assertEquals(listOf("前の配列に戻る", "*", "0", "句読点", "確定"), names(symbols, 3))
        assertSame(symbols, Layouts.of(LayoutId.FLICK12_SYM))
    }

    /** 折れは A と子音のキーだけ (。 には無い)。 */
    @Test fun turnsOnlyOnLetterKeys() {
        for (k in layout.keys.mapNotNull { (it.action as? KeyAction.Flick)?.key }) {
            assertEquals(k.consonant != null || k.vowel != null, k.turns != null)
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
        val digits = listOf("A", "K", "S", "T", "N", "H", "M", "Y", "R", "W").joinToString("") { out(it, FlickGesture.Turn(TurnDir.LEFT_DOWN)) }
        assertEquals("1234567890", digits)
        assertEquals("0", ShiftState.Once(0).applyToStroke(out("W", FlickGesture.Turn(TurnDir.LEFT_DOWN))))
        assertEquals("0", ShiftState.Locked.applyToStroke(out("W", FlickGesture.Turn(TurnDir.LEFT_DOWN))))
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

    /** 向きを少しずつ変える弧。[from]° から [sweep]° (負は反時計回り) 曲がる。長さ [len] を 20 本の線に分ける。 */
    private fun curve(from: Double, sweep: Double, len: Float) =
        path(*(0 until 20).map { from + sweep * (it + 0.5) / 20 to len / 20 }.toTypedArray(), step = 2f)

    /**
     * レビューで折れと誤った道筋。曲がり角が狭い (38° 未満) か、上下の線が左右の線に比べて短い (0.3 倍未満) ので、折れにしない。
     * 上への折れと下への折れ (数字) は、同じ条件。
     */
    @Test fun gentleBendsAndReleaseDriftAreNotTurns() {
        // 斜め 45° に弾いて 30° 曲がる (左上・右上・左下)。
        assertNull(turn(path(-150.0 to 60f, -120.0 to 60f)))
        assertNull(turn(path(-30.0 to 60f, -60.0 to 60f)))
        assertNull(turn(path(150.0 to 60f, 120.0 to 60f)))
        // 斜め 45° の 40° の弧。
        assertNull(turn(curve(-155.0, 40.0, 100f)))
        assertNull(turn(curve(155.0, -40.0, 100f)))
        // 左上 15° から上へ 50° 曲がる弧。
        assertNull(turn(curve(195.0, 50.0, 100f)))
        // 左へ長く (タップの半径の 4 倍) 弾いて、離すときに上・下へ 30px ずれる。
        assertNull(turn(path(left to tapRadius * 4, up to 30f)))
        assertNull(turn(path(left to tapRadius * 4, down to 30f)))
    }

    /** 曲がり角と長さの比の条件を足しても、傾いた折れ・丸い折れ・短い折れは取る。 */
    @Test fun tiltedRoundedAndUnevenTurnsAreStillTurns() {
        // 2 本の線を互いに近づく向きに 20° ずつ傾ける (曲がり角 50°)。
        assertEquals(TurnDir.LEFT_UP, turn(path(200.0 to 60f, -110.0 to 60f)))
        assertEquals(TurnDir.LEFT_DOWN, turn(path(160.0 to 60f, 110.0 to 60f)))
        // 互いに離れる向きに 30° ずつ傾ける (曲がり角 150°)。
        assertEquals(TurnDir.RIGHT_UP, turn(path(30.0 to 60f, -120.0 to 60f)))
        // 丸く 90° 曲げる (半径を変えても)。
        for (r in listOf(45f, 60f, 120f)) assertEquals(TurnDir.LEFT_UP, turn(arc(r, 90.0)), "arc $r")
        // 左の線が長く、上の線が短い (0.5 倍)。
        assertEquals(TurnDir.LEFT_UP, turn(path(left to 100f, up to 50f)))
        assertEquals(TurnDir.LEFT_DOWN, turn(path(left to 100f, down to 50f)))
    }

    @Test fun movingBackDownAfterTheTurnCancelsIt() {
        val back = path(left to 60f, up to 60f, down to 60f)
        assertNull(turn(back))
        assertNull(turn(path(left to 60f, down to 60f, up to 60f)))
        // 元の弾き (左) に戻る。
        val (xs, ys) = back
        assertEquals(FlickGesture.Flick(FlickDir.LEFT),
            FlickGesture.classify(xs.last(), ys.last(), tapRadius, turn = turn(back)))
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
        val g = out("K", FlickGesture.Turn(TurnDir.LEFT_UP))
        assertEquals("G", ShiftState.Once(0).applyToStroke(g))
        assertEquals("Ki", ShiftState.Once(0).applyToStroke(out("K", FlickGesture.Flick(FlickDir.LEFT))))
        assertEquals("KI", ShiftState.Locked.applyToStroke(out("K", FlickGesture.Flick(FlickDir.LEFT))))
        assertEquals("ki", ShiftState.Off.applyToStroke(out("K", FlickGesture.Flick(FlickDir.LEFT))))
    }

    /** 案内とキーの字は、日本語ではかな (かなにならない英字は小文字)、英語では送る英字のまま。 */
    @Test fun guideLabelsShowKanaInJapaneseAndLettersInEnglish() {
        fun label(name: String, g: FlickGesture, l: KeyboardLayout) = key(name, l).output(g)!!.label
        assertEquals("き", label("K", FlickGesture.Flick(FlickDir.LEFT), layout))
        assertEquals("g", label("K", FlickGesture.Turn(TurnDir.LEFT_UP), layout))
        assertEquals(listOf("a", "k", "s", "t", "n", "h", "m", "y", "r", "w"), layout.keys.filter { it.action is KeyAction.Flick && it.name != "句読点" }.map { it.label })
        assertEquals("ー", label("句読点", FlickGesture.Flick(FlickDir.DOWN), layout))
        assertEquals("。", label("句読点", FlickGesture.Tap, layout))
        assertEquals("ki", label("K", FlickGesture.Flick(FlickDir.LEFT), english))
        assertEquals("g", label("K", FlickGesture.Turn(TurnDir.LEFT_UP), english))
        assertEquals(".", label("句読点", FlickGesture.Tap, english))
        assertEquals("'", label("句読点", FlickGesture.Flick(FlickDir.DOWN), english))
        // A のキーの案内は、日本語のときも送る英字で書く。
        assertEquals(listOf("a", "i", "u", "e", "o", "1"),
            listOf<FlickGesture>(FlickGesture.Tap).plus(FlickDir.entries.map { FlickGesture.Flick(it) }).plus(FlickGesture.Turn(TurnDir.LEFT_DOWN)).map { label("A", it, layout) })
        // 数字・記号のページの句読点のキーは、日本語のときは文字のページと同じ全角の字で書く。
        val marks = listOf(FlickGesture.Tap) + FlickDir.entries.map { FlickGesture.Flick(it) }
        assertEquals(listOf("。", "、", "？", "！", "ー"), marks.map { label("句読点", it, symbols) })
        assertEquals(listOf(".", ",", "?", "!", "'"), marks.map { label("句読点", it, Flick12.symbols(english = true)) })
    }

    @Test fun movementShorterThanTheTapRadiusIsATapAndLongerIsAFlick() {
        assertEquals(FlickGesture.Tap, FlickGesture.classify(5f, 5f, 20f))
        assertEquals(FlickGesture.Flick(FlickDir.LEFT), FlickGesture.classify(-20f, 3f, 20f))
        assertEquals(FlickGesture.Flick(FlickDir.UP), FlickGesture.classify(3f, -21f, 20f))
        assertEquals(FlickGesture.Flick(FlickDir.RIGHT), FlickGesture.classify(30f, 29f, 20f))
        assertEquals(FlickGesture.Flick(FlickDir.DOWN), FlickGesture.classify(29f, 30f, 20f))
    }

    @Test fun guideLabelsAreKanaForKanaAndLettersAsTheyAre() {
        assertEquals("か", Flick12.label("ka"))
        assertEquals("を", Flick12.label("wo"))
        assertEquals("q", Flick12.label("q"))
        assertEquals("ー", Flick12.label("-"))
        assertEquals("、", Flick12.label(","))
    }

    /** 2 本の指の速打ち。前の指を離す前に次のキーを押すと、前の押下は最後に動いた位置で完了する (弾いた向きが残る)。 */
    @Test fun secondFingerCompletesTheFirstFlickAtItsLastPosition() {
        val t = TouchTracker()
        t.down(0, 100f, 100f, fresh = true)
        t.move(0, 70f, 102f)
        assertEquals(TouchTracker.Outcome.COMPLETE_THEN_START, t.down(1, 300f, 100f, fresh = false))
        assertEquals(FlickGesture.Flick(FlickDir.LEFT), FlickGesture.classify(t.completeX - 100f, t.completeY - 100f, 20f))
    }

    // ---- 英語の配列 ----

    /** 日本語が 12 キーで英語を QWERTY にしたとき。英語では QWERTY と QWERTY の記号、日本語に戻ると 12 キー。 */
    @Test fun englishQwertyWithTwelveKeyJapanese() {
        val nav = LayoutNavigator()
        nav.japaneseLetters = LayoutId.FLICK12
        nav.englishLetters = LayoutId.QWERTY
        assertEquals(LayoutId.FLICK12, nav.current)
        nav.japanese = false
        assertEquals(LayoutId.QWERTY, nav.current)
        nav.switchTo(LayoutId.SYMBOLS)
        assertEquals(LayoutId.SYMBOLS, nav.current)
        nav.back()
        assertEquals(LayoutId.QWERTY, nav.current)
        nav.japanese = true
        assertEquals(LayoutId.FLICK12, nav.current)
        nav.switchTo(LayoutId.SYMBOLS)
        assertEquals(LayoutId.FLICK12_SYM, nav.current)
        nav.back()
        assertEquals(LayoutId.FLICK12, nav.current)
    }

    /** 試作 0.1.1〜0.2.2 で 5 段 ("godan") を保存した端末は、QWERTY（ローマ字）に戻る。読めない値・未設定も同じ。 */
    @Test fun storedJapaneseLayoutFallsBackToQwerty() {
        assertEquals(LayoutId.ROMAJI, Settings.japaneseLayoutOf("godan"))
        assertEquals(LayoutId.ROMAJI, Settings.japaneseLayoutOf(null))
        assertEquals(LayoutId.ROMAJI, Settings.japaneseLayoutOf("qwerty"))
        assertEquals(LayoutId.FLICK12, Settings.japaneseLayoutOf("flick12"))
    }

    /** 英語の配列は、日本語が 12 キーのときだけ選べ、最初は 12 キー。日本語が QWERTY なら英語も QWERTY。 */
    @Test fun englishLayoutIsTwelveKeyByDefaultAndQwertyOnlyWhenChosen() {
        assertEquals(LayoutId.FLICK12_EN, Settings.englishLayoutOf(LayoutId.FLICK12, null))
        assertEquals(LayoutId.FLICK12_EN, Settings.englishLayoutOf(LayoutId.FLICK12, "flick12"))
        assertEquals(LayoutId.QWERTY, Settings.englishLayoutOf(LayoutId.FLICK12, "qwerty"))
        assertEquals(LayoutId.QWERTY, Settings.englishLayoutOf(LayoutId.ROMAJI, null))
        assertEquals(LayoutId.QWERTY, Settings.englishLayoutOf(LayoutId.ROMAJI, "flick12"))
    }
}
