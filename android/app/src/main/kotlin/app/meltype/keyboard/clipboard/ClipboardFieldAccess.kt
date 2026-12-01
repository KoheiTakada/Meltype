// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.clipboard

import android.text.InputType
import app.meltype.keyboard.input.fieldPolicy

/** 入力欄から決まる、クリップボード履歴の扱い。 */
enum class ClipboardFieldAccess {
    /** 入力欄を開いていない。コピーは記録するが、履歴は出さない。 */
    NO_FIELD,

    /** ふつうの入力欄。コピーを記録し、履歴を出す。 */
    ALLOWED,

    /** パスワード・プライベートの欄。記録も表示もしない。 */
    BLOCKED,
}

/**
 * 入力欄の無い画面 (設定アプリの一覧・ブラウザの本文など) でも、キーボードには TYPE_NULL の欄として知らされる。
 * そこでのコピーは記録する。ただし個人向けの学習を無効にした画面 (シークレットタブなど) は、欄が無くても記録しない。
 */
fun clipboardFieldAccess(inputType: Int, imeOptions: Int): ClipboardFieldAccess {
    val policy = fieldPolicy(inputType, imeOptions)
    return when {
        !policy.recordsClipboard -> ClipboardFieldAccess.BLOCKED
        inputType == InputType.TYPE_NULL -> ClipboardFieldAccess.NO_FIELD
        else -> ClipboardFieldAccess.ALLOWED
    }
}
