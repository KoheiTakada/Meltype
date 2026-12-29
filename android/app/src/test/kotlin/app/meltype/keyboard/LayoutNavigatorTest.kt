// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard

import app.meltype.keyboard.layout.LayoutId
import app.meltype.keyboard.layout.LayoutNavigator
import kotlin.test.*

class LayoutNavigatorTest {
    @Test fun lettersFollowTheCoreLanguageMode() {
        val n = LayoutNavigator()
        assertEquals(LayoutId.ROMAJI, n.current)
        n.japanese = false; assertEquals(LayoutId.QWERTY, n.current)
        n.japanese = true; assertEquals(LayoutId.ROMAJI, n.current)
    }
    @Test fun fieldsStartWithTheirKeypadOrLetters() {
        val n = LayoutNavigator()
        n.start(LayoutId.PHONE); assertEquals(LayoutId.PHONE, n.current)
        n.switchTo(LayoutId.SYMBOLS)
        n.start(LayoutId.DATE); assertEquals(LayoutId.DATE, n.current)
        n.start(keypad = null); assertEquals(LayoutId.ROMAJI, n.current)
        assertNull(n.keypad)
    }
    @Test fun keypadReachesSymbolsAndLettersAndComesBack() {
        val n = LayoutNavigator()
        n.start(LayoutId.NUMBER)
        n.switchTo(LayoutId.SYMBOLS); assertEquals(LayoutId.SYMBOLS, n.current)
        n.openFirstPage(); assertEquals(LayoutId.NUMBER, n.current)
        n.back(); assertEquals(LayoutId.ROMAJI, n.current)
        n.switchTo(LayoutId.SYMBOLS); n.switchTo(LayoutId.SYMBOLS2)
        n.openFirstPage(); assertEquals(LayoutId.NUMBER, n.current)
        n.openEmoji(); n.switchTo(LayoutId.NUMBER)
        assertFalse(n.emojiOpen); assertEquals(LayoutId.NUMBER, n.current)
    }
    @Test fun firstPageIsTheKeypadOrTheLettersOfTheField() {
        val n = LayoutNavigator()
        n.start(LayoutId.PHONE)
        n.back(); n.openFirstPage(); assertEquals(LayoutId.PHONE, n.current)
        n.start(keypad = null)
        n.switchTo(LayoutId.SYMBOLS); n.openFirstPage(); assertEquals(LayoutId.ROMAJI, n.current)
    }
    @Test fun symbolPagesReturnToTheLettersOfTheCurrentLanguage() {
        val n = LayoutNavigator()
        for (japanese in listOf(true, false)) {
            n.japanese = japanese
            n.start(keypad = null)
            n.switchTo(LayoutId.SYMBOLS)
            n.switchTo(LayoutId.SYMBOLS2)
            assertEquals(LayoutId.SYMBOLS2, n.current)
            n.back()
            assertEquals(n.letters, n.current)
        }
    }
    @Test fun emojiPanelKeepsThePage() {
        val n = LayoutNavigator()
        n.switchTo(LayoutId.SYMBOLS)
        n.openEmoji(); assertTrue(n.emojiOpen)
        n.back(); assertEquals(LayoutId.SYMBOLS, n.current)
        n.switchTo(LayoutId.SYMBOLS); assertFalse(n.emojiOpen)
        assertEquals(LayoutId.SYMBOLS, n.current)
        n.openEmoji(); n.closeEmoji(); assertFalse(n.emojiOpen)
    }
}
