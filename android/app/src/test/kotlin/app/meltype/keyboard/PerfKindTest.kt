// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard

import app.meltype.keyboard.layout.*
import kotlin.test.*

class PerfKindTest {
    @Test fun allRomajiKeysAreIndistinguishableInLogs() {
        assertEquals(setOf("romaji"), "aq-,.".map { perfKind(KeyAction.Romaji(it)) }.toSet())
    }
    @Test fun allTextKeysAreIndistinguishableInLogs() {
        assertEquals(setOf("text"), "aZ1@「".map { perfKind(KeyAction.Text(it.toString())) }.toSet())
    }
    @Test fun supportedKeysLogOnlyTheirKindNotUserContent() {
        val kinds = LayoutId.entries.flatMap { Layouts.of(it).keys }.map { perfKind(it.action) }.toSet()
        // 5 段の配列には あa のキー (language) と、指の動きで文字が決まるキー (godan) がある。12 キーには ← → (arrow) と絵文字のキーがある。
        assertEquals(setOf("romaji","text","delete","space","enter","shift","switch","back","language","godan","arrow","emoji"), kinds)
        assertTrue(kinds.all { name -> name.all { it in 'a'..'z' } })
    }
}
