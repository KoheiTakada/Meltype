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

    @Test fun sourceTrackerFreezesFieldAndLetsStoreResolveProviderWhenSourceIsMissing() {
        val tracker = ClipboardSourceTracker()
        val chrome = ClipboardFieldState(ClipboardFieldAccess.NO_FIELD, "com.android.chrome")

        val fromChrome = requireNotNull(tracker.resolve(selfPkg, chrome, internalToken = null))
        val withoutField = requireNotNull(tracker.resolve(selfPkg, null, internalToken = null))
        assertEquals("com.android.chrome", fromChrome.packageName)
        assertFalse(fromChrome.preserveExisting)
        assertNull(withoutField.packageName)
        assertFalse(withoutField.preserveExisting)
    }

    @Test fun internalRecopyKeepsItsSourceAndOnlyItsOwnTokenIsDeduplicated() {
        val tracker = ClipboardSourceTracker()
        val pasteTarget = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, "com.example.notes")
        val marker = tracker.newInternalCopyToken("com.android.chrome")

        // 外部アプリで同文をコピーした場合は内部コピーの通知より先に届いても、元のアプリを使う。
        val externalCopy = requireNotNull(tracker.resolve(selfPkg, pasteTarget, internalToken = null))
        assertEquals("com.example.notes", externalCopy.packageName)
        assertFalse(externalCopy.preserveExisting)

        val queued = requireNotNull(tracker.resolve(selfPkg, pasteTarget, marker))
        assertNull(tracker.resolve(selfPkg, pasteTarget, marker))
        assertEquals("com.android.chrome", queued.packageName)
        assertTrue(queued.preserveExisting)
        assertEquals(externalCopy, tracker.resolve(selfPkg, pasteTarget, internalToken = null))

        // 旧履歴をコピーしても、コピー元不明を維持する。
        val legacy = tracker.newInternalCopyToken(null)
        val resolvedLegacy = requireNotNull(tracker.resolve(selfPkg, pasteTarget, legacy))
        assertNull(resolvedLegacy.packageName)
        assertTrue(resolvedLegacy.preserveExisting)
    }

    @Test fun editorSourceIsFixedWhenTheNotificationArrives() {
        val tracker = ClipboardSourceTracker()
        val editorField = ClipboardFieldState(ClipboardFieldAccess.ALLOWED, selfPkg)
        tracker.enterEditor("com.example.browser")
        val queued = requireNotNull(tracker.resolve(selfPkg, editorField, internalToken = null))

        tracker.leaveEditor()
        assertEquals("com.example.browser", queued.packageName)
        assertTrue(queued.preserveExisting)
        val insideSettings = requireNotNull(tracker.resolve(selfPkg, editorField, internalToken = null))
        assertNull(insideSettings.packageName)
        assertTrue(insideSettings.preserveExisting)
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
