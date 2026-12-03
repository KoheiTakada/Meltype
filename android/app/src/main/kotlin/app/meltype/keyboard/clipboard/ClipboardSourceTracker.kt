// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.clipboard

import android.content.ClipData
import android.os.PersistableBundle
import java.util.UUID

/**
 * onStartInput で受け取った画面のクリップボード扱いとコピー元候補パッケージ名。
 * NO_FIELD (TYPE_NULL) でも packageName を捨てずに保持し、コピー元の推定に使う。
 */
internal data class ClipboardFieldState(
    val access: ClipboardFieldAccess,
    val packageName: String?,
) {
    val canRecord: Boolean get() = access != ClipboardFieldAccess.BLOCKED
    val canDisplay: Boolean get() = access == ClipboardFieldAccess.ALLOWED
    val isBlocked: Boolean get() = access == ClipboardFieldAccess.BLOCKED

    fun sourcePackageExcluding(selfPackage: String): String? =
        if (!canRecord) null else packageName?.takeIf { it.isNotBlank() && it != selfPackage }
}

/** コピー観測時の欄 [atCopy] と裏スレッド実行時の欄 [now] から、記録してよいか判定する。 */
internal fun shouldCaptureClipboardCopy(
    atCopy: ClipboardFieldState?,
    now: ClipboardFieldState?,
): Boolean {
    if (atCopy?.isBlocked == true) return false
    if (now === atCopy) return true
    // 入力欄の無い画面 (null / NO_FIELD) でコピーした直後に通常欄へ移った場合も記録を落とさない。
    return (atCopy == null || atCopy.access == ClipboardFieldAccess.NO_FIELD) && now?.isBlocked != true
}

/**
 * コピー元パッケージ名の解決結果。
 * [preserveExisting] が true のときは Meltype 自身の再コピー・URL クリーニング・編集からのコピーなので、
 * 貼り付け先アプリや Meltype 自身のパッケージ名で上書きしない。
 */
internal data class ResolvedClipboardSource(
    val packageName: String?,
    val preserveExisting: Boolean,
)

/**
 * Meltype 自身による再コピー・URL クリーニング・編集画面でのコピー時に、
 * 元クリップの source_package を維持するためのインメモリ追跡器。
 */
internal class ClipboardSourceTracker {
    private data class PendingInternalCopy(
        val token: String,
        val sourcePackage: String?,
        var observed: Boolean = false,
    )

    private var pending: PendingInternalCopy? = null
    private var editorActive = false
    private var activeEditorSource: String? = null

    @Synchronized
    fun newInternalCopyToken(sourcePackage: String?): String {
        val token = UUID.randomUUID().toString()
        pending = PendingInternalCopy(token, sourcePackage)
        return token
    }

    fun markInternalCopy(clip: ClipData, sourcePackage: String?): ClipData {
        val extras = PersistableBundle(clip.description.extras ?: PersistableBundle())
        extras.putString(INTERNAL_COPY_TOKEN, newInternalCopyToken(sourcePackage))
        clip.description.extras = extras
        return clip
    }

    @Synchronized
    fun enterEditor(sourcePackage: String?) {
        editorActive = true
        activeEditorSource = sourcePackage?.takeIf { it.isNotBlank() }
    }

    @Synchronized
    fun leaveEditor() {
        editorActive = false
        activeEditorSource = null
    }

    @Synchronized
    fun resolve(
        selfPackage: String,
        field: ClipboardFieldState?,
        internalToken: String?,
    ): ResolvedClipboardSource? {
        val marked = pending
        if (marked != null && marked.token == internalToken) {
            // 1 回の setPrimaryClip に複数の通知が来ても、同じトークンは一度だけ処理する。
            if (marked.observed) return null
            marked.observed = true
            return ResolvedClipboardSource(marked.sourcePackage, preserveExisting = true)
        }

        if (field?.packageName == selfPackage) {
            return ResolvedClipboardSource(
                packageName = if (editorActive) activeEditorSource else null,
                preserveExisting = true,
            )
        }

        // コピー元の欄だけ通知時に確定する。URI の提供元は必要な場合に DB ワーカーで調べる。
        return ResolvedClipboardSource(field?.sourcePackageExcluding(selfPackage), preserveExisting = false)
    }

    companion object {
        const val INTERNAL_COPY_TOKEN = "app.meltype.clipboard.INTERNAL_COPY_TOKEN"
        val shared = ClipboardSourceTracker()
    }
}
