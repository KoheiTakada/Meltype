// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import app.meltype.keyboard.clipboard.ClipboardFieldAccess
import app.meltype.keyboard.clipboard.clipboardFieldAccess
import kotlin.test.Test
import kotlin.test.assertEquals

class ClipboardFieldAccessTest {
    private val text = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL
    private val private = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

    @Test fun aScreenWithoutAnInputFieldStillRecordsCopies() {
        // 設定アプリの一覧やブラウザの本文でコピーしたとき。0.1.27 ではここで記録をやめていた。
        assertEquals(ClipboardFieldAccess.NO_FIELD, clipboardFieldAccess(InputType.TYPE_NULL, 0))
    }

    @Test fun anOrdinaryFieldRecordsAndShowsTheHistory() {
        assertEquals(ClipboardFieldAccess.ALLOWED, clipboardFieldAccess(text, 0))
        assertEquals(ClipboardFieldAccess.ALLOWED, clipboardFieldAccess(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, 0))
    }

    @Test fun passwordAndPrivateFieldsNeitherRecordNorShow() {
        assertEquals(ClipboardFieldAccess.BLOCKED, clipboardFieldAccess(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0))
        assertEquals(ClipboardFieldAccess.BLOCKED, clipboardFieldAccess(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, 0))
        assertEquals(ClipboardFieldAccess.BLOCKED, clipboardFieldAccess(text, private))
    }

    @Test fun aPrivateScreenWithoutAnInputFieldDoesNotRecord() {
        // シークレットタブの本文など、欄が無くても覚えないように求める画面。
        assertEquals(ClipboardFieldAccess.BLOCKED, clipboardFieldAccess(InputType.TYPE_NULL, private))
    }
}
