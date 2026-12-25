// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard

import app.meltype.keyboard.input.TouchTracker
import app.meltype.keyboard.layout.*
import kotlin.test.*

class GodanTest {
    private fun key(mode: GodanMode, name: String): Pair<Key, GodanKey> {
        val k = Godan.layout(mode).keys.single { it.name == name }
        return k to (k.action as KeyAction.Godan).key
    }

    private fun out(mode: GodanMode, name: String, gesture: GodanGesture, voice: Int = 0): String? =
        when (val o = Godan.output(key(mode, name).second, gesture, voice)) {
            is GodanOutput.Type -> o.text
            GodanOutput.Voice -> "<voice>"
            null -> null
        }

    private val dirs = listOf(FlickDir.LEFT, FlickDir.UP, FlickDir.RIGHT, FlickDir.DOWN)

    /** キーごとに タップ / 左 / 上 / 右 / 下 / 長押し で送るもの。"" は何も起きない。 */
    private fun table(mode: GodanMode): Map<String, List<String>> =
        listOf("A", "I", "U", "E", "O", "K", "S", "T", "N", "H", "M", "Y", "R", "W", "濁点", "句読点").mapNotNull { name ->
            if (Godan.layout(mode).keys.none { it.name == name }) return@mapNotNull null
            name to (listOf(out(mode, name, GodanGesture.Tap)) + dirs.map { out(mode, name, GodanGesture.Flick(it)) } +
                out(mode, name, GodanGesture.Hold)).map { it ?: "" }
        }.toMap()

    @Test fun flickAssignmentSendsVowelsInTwelveKeyDirections() {
        val expected = mapOf(
            "A" to listOf("a", "", "", "", "1", "a"),
            "I" to listOf("i", "", "", "", "4", "i"),
            "U" to listOf("u", "", "", "", "7", "u"),
            "E" to listOf("e", "", "", "", "", "e"),
            "O" to listOf("o", "", "", "", "", "o"),
            "K" to listOf("k", "ki", "ku", "ke", "ko", "q"),
            "S" to listOf("s", "si", "su", "se", "so", "j"),
            "T" to listOf("t", "ti", "tu", "te", "to", "c"),
            "N" to listOf("n", "ni", "nu", "ne", "no", "n"),
            "H" to listOf("h", "hi", "hu", "he", "ho", "f"),
            "M" to listOf("m", "mi", "mu", "me", "mo", "l"),
            "Y" to listOf("y", "", "yu", "", "yo", "x"),
            "R" to listOf("r", "ri", "ru", "re", "ro", "r"),
            "W" to listOf("w", "", "", "", "wo", "v"),
            "濁点" to listOf("<voice>", ",", "-", ".", "?", "<voice>"),
        )
        assertEquals(expected, table(GodanMode.FLICK))
        assertEquals(expected, table(GodanMode.BOTH))
    }

    @Test fun slideAssignmentKeepsGodanFlicksExceptTheVowelSideAndDuplicates() {
        val expected = mapOf(
            "A" to listOf("a", "", "", "", "1", "a"),
            "I" to listOf("i", "", "", "", "4", "i"),
            "U" to listOf("u", "", "", "", "7", "u"),
            "E" to listOf("e", "", "", "", "", "e"),
            "O" to listOf("o", "", "", "", "", "o"),
            "K" to listOf("k", "", "q", "g", "2", "k"),
            "S" to listOf("s", "", "j", "z", "5", "s"),
            "T" to listOf("t", "", "c", "d", "8", "t"),
            "N" to listOf("n", "", "", "nn", "0", "n"),
            "H" to listOf("h", "p", "f", "b", "3", "h"),
            "M" to listOf("m", "my", "l", "", "6", "m"),
            "Y" to listOf("y", "", "x", "", "9", "y"),
            "R" to listOf("r", "", "", "", "", "r"),
            "W" to listOf("w", "", "v", "", "", "w"),
            "句読点" to listOf(",", ",", "-", ".", "?", ","),
        )
        assertEquals(expected, table(GodanMode.SLIDE))
    }

    @Test fun slidingAddsTheVowelOfTheKeyWhereTheFingerIsLifted() {
        for (mode in listOf(GodanMode.BOTH, GodanMode.SLIDE)) {
            for (c in "kstnhmyrw") for (v in "aiueo") {
                assertEquals("$c$v", out(mode, c.uppercase(), GodanGesture.Slide(v)))
            }
        }
    }

    @Test fun voiceKeyMakesTheNextConsonantVoiced() {
        assertEquals("g", out(GodanMode.BOTH, "K", GodanGesture.Tap, voice = 1))
        assertEquals("gi", out(GodanMode.BOTH, "K", GodanGesture.Flick(FlickDir.LEFT), voice = 1))
        assertEquals("ga", out(GodanMode.BOTH, "K", GodanGesture.Slide('a'), voice = 1))
        assertEquals("zu", out(GodanMode.FLICK, "S", GodanGesture.Flick(FlickDir.UP), voice = 1))
        assertEquals("de", out(GodanMode.FLICK, "T", GodanGesture.Flick(FlickDir.RIGHT), voice = 1))
        assertEquals("bo", out(GodanMode.FLICK, "H", GodanGesture.Flick(FlickDir.DOWN), voice = 1))
        assertEquals("pi", out(GodanMode.FLICK, "H", GodanGesture.Flick(FlickDir.LEFT), voice = 2))
        // か行は半濁音が無い。な行などは濁音が無い。長押しの英字は変えない。
        assertEquals("ki", out(GodanMode.FLICK, "K", GodanGesture.Flick(FlickDir.LEFT), voice = 2))
        assertEquals("na", out(GodanMode.BOTH, "N", GodanGesture.Slide('a'), voice = 1))
        assertEquals("q", out(GodanMode.FLICK, "K", GodanGesture.Hold, voice = 1))
        assertEquals("a", out(GodanMode.FLICK, "A", GodanGesture.Tap, voice = 1))
    }

    @Test fun movementShorterThanTheTapRadiusIsATapOrALongPress() {
        assertEquals(GodanGesture.Tap, GodanGesture.classify(5f, 5f, 20f, heldMs = 100, longMs = 400, slideVowel = null))
        assertEquals(GodanGesture.Hold, GodanGesture.classify(5f, 5f, 20f, heldMs = 400, longMs = 400, slideVowel = null))
        assertEquals(GodanGesture.Flick(FlickDir.LEFT), GodanGesture.classify(-20f, 3f, 20f, heldMs = 100, longMs = 400, slideVowel = null))
        assertEquals(GodanGesture.Flick(FlickDir.UP), GodanGesture.classify(3f, -21f, 20f, heldMs = 100, longMs = 400, slideVowel = null))
        assertEquals(GodanGesture.Flick(FlickDir.RIGHT), GodanGesture.classify(30f, 29f, 20f, heldMs = 100, longMs = 400, slideVowel = null))
        assertEquals(GodanGesture.Flick(FlickDir.DOWN), GodanGesture.classify(29f, 30f, 20f, heldMs = 100, longMs = 400, slideVowel = null))
    }

    @Test fun movingAfterTheLongPressTimeStillFlicks() {
        assertEquals(GodanGesture.Flick(FlickDir.DOWN), GodanGesture.classify(0f, 40f, 20f, heldMs = 900, longMs = 400, slideVowel = null))
    }

    @Test fun liftingOnAVowelKeyIsASlideEvenWhenTheMoveIsShortOrSlow() {
        assertEquals(GodanGesture.Slide('a'), GodanGesture.classify(-90f, 0f, 20f, heldMs = 1500, longMs = 400, slideVowel = 'a'))
    }

    /** 外側の画面の列の境目。母音の列は 1〜2.3、K の列は 2.3〜3.6。母音のキーの右から 1/4 (2.3 - 0.325 = 1.975) は滑らせたことにしない。 */
    @Test fun aFlickThatOnlyReachesTheRightEdgeOfAVowelKeyIsNotASlide() {
        val layout = Godan.layout(GodanMode.BOTH)
        val k = key(GodanMode.BOTH, "K").second
        assertEquals(null, Godan.slideVowel(layout, k, 2.30f, 0.5f))   // K の上
        assertEquals(null, Godan.slideVowel(layout, k, 2.29f, 0.5f))   // A の右の端
        assertEquals(null, Godan.slideVowel(layout, k, 1.976f, 0.5f))
        assertEquals('a', Godan.slideVowel(layout, k, 1.974f, 0.5f))
        assertEquals('a', Godan.slideVowel(layout, k, 1.2f, 0.5f))
        assertEquals('o', Godan.slideVowel(layout, k, 1.5f, 4.5f))    // K から O へ斜めに
        // T (2 行目) から I へ。
        assertEquals('u', Godan.slideVowel(layout, key(GodanMode.BOTH, "T").second, 1.5f, 2.5f))
    }

    /** 右の端を除くのは、隣の列から左へ弾く割り当てと競合するときだけ。 */
    @Test fun theRightEdgeOfAVowelKeyIsASlideWhenNoLeftFlickCompetes() {
        // 滑らせるだけ: K の左に弾く割り当てが無いので、A の右の端でも滑らせたもの。
        val slideOnly = Godan.layout(GodanMode.SLIDE)
        assertEquals('a', Godan.slideVowel(slideOnly, key(GodanMode.SLIDE, "K").second, 2.29f, 0.5f))
        assertEquals('a', Godan.slideVowel(slideOnly, key(GodanMode.SLIDE, "K").second, 1.976f, 0.5f))
        // H の列 (3.6〜) から 1 列越えて A の右の端へ: H の左弾きは K の列までなので競合しない。
        val both = Godan.layout(GodanMode.BOTH)
        assertEquals('a', Godan.slideVowel(both, key(GodanMode.BOTH, "H").second, 2.29f, 0.5f))
        assertEquals('e', Godan.slideVowel(both, key(GodanMode.BOTH, "R").second, 2.29f, 3.5f))
    }

    /** 濁点は削除・空白・確定などで取り消し、シフトの前後では残す (゛ → シフト → K で Ga)。 */
    @Test fun voiceIsKeptOnlyAcrossShift() {
        assertTrue(Godan.keepsVoice(KeyAction.Shift))
        for (a in listOf(KeyAction.Delete, KeyAction.Space, KeyAction.Enter, KeyAction.Language, KeyAction.Switch(LayoutId.SYMBOLS), KeyAction.Typed("ka"))) {
            assertFalse(Godan.keepsVoice(a), a.toString())
        }
    }

    @Test fun slidingIsOffInFlickOnlyModeAndFromVowelKeys() {
        val flickOnly = Godan.layout(GodanMode.FLICK)
        assertEquals(null, Godan.slideVowel(flickOnly, key(GodanMode.FLICK, "K").second, 1.2f, 0.5f))
        val both = Godan.layout(GodanMode.BOTH)
        assertEquals(null, Godan.slideVowel(both, key(GodanMode.BOTH, "A").second, 1.5f, 1.5f))
    }

    @Test fun layoutHasFiveRowsWithoutOverlapAndNamesEveryKey() {
        for (mode in GodanMode.entries) {
            val layout = Godan.layout(mode)
            assertEquals(LayoutId.GODAN, layout.id)
            assertEquals(5, layout.rows)
            assertEquals(5.9f, layout.columns, 0.001f)
            for (a in layout.keys) for (b in layout.keys) if (a !== b) {
                val overlap = a.col < b.col + b.width - 0.001f && b.col < a.col + a.width - 0.001f &&
                    a.row < b.row + b.rowSpan && b.row < a.row + a.rowSpan
                assertFalse(overlap, "${a.name} / ${b.name}")
            }
            // 隙間なく埋まっている (どこを押してもキーがある)。
            for (row in 0 until 5) assertEquals(5.9f, layout.keys.filter { row in it.row until it.row + it.rowSpan }.sumOf { it.width.toDouble() }.toFloat(), 0.001f)
            assertEquals(layout.keys.size, layout.keys.map { it.name }.toSet().size)
            assertTrue(layout.keys.all { it.name.isNotBlank() })
            assertEquals(listOf(KeyAction.Delete), layout.keys.map { it.action }.filter { it.repeats })
            assertSame(layout, layout.withoutEmoji())
        }
    }

    @Test fun guideLabelsAreKanaForKanaAndUppercaseForLetters() {
        assertEquals("が", Godan.label("ga"))
        assertEquals("ん", Godan.label("nn"))
        assertEquals("を", Godan.label("wo"))
        assertEquals("Q", Godan.label("q"))
        assertEquals("ー", Godan.label("-"))
        assertEquals("、", Godan.label(","))
    }

    @Test fun japaneseLettersUseGodanOnlyWhenSelected() {
        val nav = LayoutNavigator()
        assertEquals(LayoutId.ROMAJI, nav.current)
        nav.japaneseLetters = LayoutId.GODAN
        assertEquals(LayoutId.GODAN, nav.current)
        nav.japanese = false
        assertEquals(LayoutId.QWERTY, nav.current)
        nav.japanese = true
        nav.switchTo(LayoutId.SYMBOLS)
        assertEquals(LayoutId.SYMBOLS, nav.current)
        nav.back()
        assertEquals(LayoutId.GODAN, nav.current)
        nav.japaneseLetters = LayoutId.FLICK12
        assertEquals(LayoutId.FLICK12, nav.current)
        nav.japaneseLetters = LayoutId.ROMAJI
        assertEquals(LayoutId.ROMAJI, nav.current)
    }

    /** 2 本の指の速打ち。前の指を離す前に次のキーを押すと、前の押下は最後に動いた位置で完了する (弾いた向きが残る)。 */
    @Test fun secondFingerCompletesTheFirstFlickAtItsLastPosition() {
        val t = TouchTracker()
        t.down(0, 100f, 100f, fresh = true)
        t.move(0, 70f, 102f)
        assertEquals(TouchTracker.Outcome.COMPLETE_THEN_START, t.down(1, 300f, 100f, fresh = false))
        assertEquals(GodanGesture.Flick(FlickDir.LEFT),
            GodanGesture.classify(t.completeX - 100f, t.completeY - 100f, 20f, heldMs = 80, longMs = 400, slideVowel = null))
    }
}
