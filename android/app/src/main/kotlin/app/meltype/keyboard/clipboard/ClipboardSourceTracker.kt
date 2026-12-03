// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.clipboard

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
        val sourcePackage: String?,
        val expectedText: String?,
        val expectedUri: String?,
        val expiresAtMs: Long,
    )

    private var pending: PendingInternalCopy? = null
    private var editorActive = false
    private var activeEditorSource: String? = null

    @Synchronized
    fun expectInternalCopy(
        sourcePackage: String?,
        text: String? = null,
        uri: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        pending = PendingInternalCopy(
            sourcePackage = sourcePackage?.takeIf { it.isNotBlank() },
            expectedText = text,
            expectedUri = uri,
            expiresAtMs = nowMs + INTERNAL_COPY_WINDOW_MS,
        )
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
        clipText: String?,
        clipUri: String?,
        contentProviderPackage: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): ResolvedClipboardSource {
        val queued = pending
        if (queued != null) {
            if (nowMs > queued.expiresAtMs) {
                pending = null
            } else if (matchesPending(queued, clipText, clipUri)) {
                // Android の ClipboardService は 1 回の setPrimaryClip で通知を複数回送ることがあるため、
                // 期限切れか別の内容が届くまで同一内容の内部コピー扱いを維持する。
                return ResolvedClipboardSource(queued.sourcePackage, preserveExisting = true)
            } else {
                pending = null
            }
        }

        if (field?.packageName == selfPackage) {
            return ResolvedClipboardSource(
                packageName = if (editorActive) activeEditorSource else null,
                preserveExisting = true,
            )
        }

        val fromField = field?.sourcePackageExcluding(selfPackage)
        val fromProvider = contentProviderPackage?.takeIf { it.isNotBlank() && it != selfPackage }
        return ResolvedClipboardSource(fromField ?: fromProvider, preserveExisting = false)
    }

    private fun matchesPending(
        queued: PendingInternalCopy,
        clipText: String?,
        clipUri: String?,
    ): Boolean = when {
        queued.expectedUri != null -> clipUri == queued.expectedUri
        queued.expectedText != null -> clipText == queued.expectedText
        else -> true
    }

    companion object {
        // setPrimaryClip から OnPrimaryClipChangedListener が届くまでの猶予時間。
        const val INTERNAL_COPY_WINDOW_MS = 5_000L
        val shared = ClipboardSourceTracker()
    }
}
