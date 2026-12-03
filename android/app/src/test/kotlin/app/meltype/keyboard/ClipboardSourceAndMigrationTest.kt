// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard

import app.meltype.keyboard.clipboard.ClipboardFieldAccess
import app.meltype.keyboard.clipboard.ClipboardFieldState
import app.meltype.keyboard.clipboard.ClipboardHistoryStore
import app.meltype.keyboard.clipboard.ClipboardSourceTracker
import app.meltype.keyboard.clipboard.clipboardSchemaMigrationStatements
import app.meltype.keyboard.clipboard.shouldCaptureClipboardCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipboardSourceAndMigrationTest {
    private val selfPkg = "app.meltype.keyboard.debug"

    @Test fun fieldStateRetainsSourcePackageForAllowedAndNoFieldButBlocksProtected() {
        val allowed = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, "com.example.notes")
        assertTrue(allowed.canRecord)
        assertTrue(allowed.canDisplay)
        assertFalse(allowed.isBlocked)
        assertEquals("com.example.notes", allowed.sourcePackageExcluding(selfPkg))

        val noField = ClipboardFieldState(ClipboardFieldAccess.NO_FIELD, "com.android.chrome")
        assertTrue(noField.canRecord)
        assertFalse(noField.canDisplay)
        assertFalse(noField.isBlocked)
        assertEquals("com.android.chrome", noField.sourcePackageExcluding(selfPkg))

        val blocked = ClipboardFieldState(ClipboardFieldAccess.BLOCKED, "com.example.bank")
        assertFalse(blocked.canRecord)
        assertFalse(blocked.canDisplay)
        assertTrue(blocked.isBlocked)
        assertNull(blocked.sourcePackageExcluding(selfPkg))
    }

    @Test fun captureGuardAllowsNoFieldTransitionToAllowedButBlocksProtectedFields() {
        val noField = ClipboardFieldState(ClipboardFieldAccess.NO_FIELD, "com.android.chrome")
        val allowed = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, "com.example.notes")
        val otherAllowed = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, "com.example.mail")
        val blocked = ClipboardFieldState(ClipboardFieldAccess.BLOCKED, "com.example.bank")

        assertTrue(shouldCaptureClipboardCopy(noField, noField))
        assertTrue(shouldCaptureClipboardCopy(noField, allowed))
        assertFalse(shouldCaptureClipboardCopy(noField, blocked))

        assertTrue(shouldCaptureClipboardCopy(null, allowed))
        assertFalse(shouldCaptureClipboardCopy(null, blocked))

        assertTrue(shouldCaptureClipboardCopy(allowed, allowed))
        assertFalse(shouldCaptureClipboardCopy(allowed, otherAllowed))

        assertFalse(shouldCaptureClipboardCopy(blocked, blocked))
        assertFalse(shouldCaptureClipboardCopy(blocked, allowed))
    }

    @Test fun sourceTrackerResolvesNoFieldAndContentProviderFallback() {
        val tracker = ClipboardSourceTracker()
        val noFieldChrome = ClipboardFieldState(ClipboardFieldAccess.NO_FIELD, "com.android.chrome")

        val fromNoField = tracker.resolve(
            selfPackage = selfPkg,
            field = noFieldChrome,
            clipText = "copied article",
            clipUri = null,
            contentProviderPackage = null,
        )
        assertEquals("com.android.chrome", fromNoField.packageName)
        assertFalse(fromNoField.preserveExisting)

        val fromProvider = tracker.resolve(
            selfPackage = selfPkg,
            field = null,
            clipText = null,
            clipUri = "content://com.example.photos.provider/1",
            contentProviderPackage = "com.example.photos",
        )
        assertEquals("com.example.photos", fromProvider.packageName)
        assertFalse(fromProvider.preserveExisting)

        val ownProviderIgnored = tracker.resolve(
            selfPackage = selfPkg,
            field = null,
            clipText = null,
            clipUri = "content://$selfPkg.clipboard/1",
            contentProviderPackage = selfPkg,
        )
        assertNull(ownProviderIgnored.packageName)
    }

    @Test fun internalRecopyAndUrlCleanPreserveOriginalSourceAndNeverUsePasteTarget() {
        val tracker = ClipboardSourceTracker()
        val pasteTarget = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, "com.example.notes")

        // 元のコピー元 (Chrome) を維持し、貼り付け先 (Notes) で上書きしない。
        tracker.expectInternalCopy("com.android.chrome", text = "https://example.com", nowMs = 1_000L)
        val recopied = tracker.resolve(
            selfPackage = selfPkg,
            field = pasteTarget,
            clipText = "https://example.com",
            clipUri = null,
            contentProviderPackage = null,
            nowMs = 1_200L,
        )
        assertEquals("com.android.chrome", recopied.packageName)
        assertTrue(recopied.preserveExisting)

        // Android 15 などで 1 回の setPrimaryClip から複数回リスナーが発火しても維持する。
        val duplicateCallback = tracker.resolve(
            selfPackage = selfPkg,
            field = pasteTarget,
            clipText = "https://example.com",
            clipUri = null,
            contentProviderPackage = null,
            nowMs = 1_215L,
        )
        assertEquals("com.android.chrome", duplicateCallback.packageName)
        assertTrue(duplicateCallback.preserveExisting)

        // 別の内容のコピーが届いたら通常の外部コピーとして現在アプリを使う。
        val externalAfter = tracker.resolve(
            selfPackage = selfPkg,
            field = pasteTarget,
            clipText = "new text",
            clipUri = null,
            contentProviderPackage = null,
            nowMs = 1_300L,
        )
        assertEquals("com.example.notes", externalAfter.packageName)
        assertFalse(externalAfter.preserveExisting)

        // コピー元不明の旧履歴や画像を再コピーしても、貼り付け先や Meltype 自身で上書きしない。
        val ownUri = "content://$selfPkg.clipboard/42"
        tracker.expectInternalCopy(null, uri = ownUri, nowMs = 2_000L)
        val legacyMedia = tracker.resolve(
            selfPackage = selfPkg,
            field = pasteTarget,
            clipText = null,
            clipUri = ownUri,
            contentProviderPackage = selfPkg,
            nowMs = 2_100L,
        )
        assertNull(legacyMedia.packageName)
        assertTrue(legacyMedia.preserveExisting)
    }

    @Test fun editorCopyPreservesOriginalSourceAndNeverRecordsMeltypePackage() {
        val tracker = ClipboardSourceTracker()
        val editorField = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, selfPkg)

        tracker.enterEditor("com.example.browser")
        val insideEditor = tracker.resolve(
            selfPackage = selfPkg,
            field = editorField,
            clipText = "edited snippet",
            clipUri = null,
            contentProviderPackage = null,
        )
        assertEquals("com.example.browser", insideEditor.packageName)
        assertTrue(insideEditor.preserveExisting)

        tracker.leaveEditor()
        val insideSettings = tracker.resolve(
            selfPackage = selfPkg,
            field = editorField,
            clipText = "settings text",
            clipUri = null,
            contentProviderPackage = null,
        )
        assertNull(insideSettings.packageName)
        assertTrue(insideSettings.preserveExisting)
    }

    @Test fun expiredInternalCopyDoesNotHijackLaterExternalCopy() {
        val tracker = ClipboardSourceTracker()
        val notes = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, "com.example.notes")
        tracker.expectInternalCopy("com.android.chrome", text = "same", nowMs = 1_000L)

        val later = tracker.resolve(
            selfPackage = selfPkg,
            field = notes,
            clipText = "same",
            clipUri = null,
            contentProviderPackage = null,
            nowMs = 1_000L + ClipboardSourceTracker.INTERNAL_COPY_WINDOW_MS + 1L,
        )
        assertEquals("com.example.notes", later.packageName)
        assertFalse(later.preserveExisting)
    }

    @Test fun schemaMigrationAddsSourcePackageColumnFromV1ToV2() {
        assertEquals(2, ClipboardHistoryStore.SCHEMA_VERSION)
        assertEquals(
            listOf("ALTER TABLE clips ADD COLUMN source_package TEXT"),
            clipboardSchemaMigrationStatements(1, 2),
        )
        assertEquals(emptyList(), clipboardSchemaMigrationStatements(2, 2))
    }
}
