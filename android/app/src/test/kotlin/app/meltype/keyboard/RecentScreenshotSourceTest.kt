// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 KoheiTakada
package app.meltype.keyboard

import app.meltype.keyboard.clipboard.RecentScreenshotSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecentScreenshotSourceTest {
    @Test fun screenshotPathUsesDataOnApi26Through28AndRelativePathFrom29() {
        for (api in 26..28) assertEquals("_data", RecentScreenshotSource.screenshotPathColumn(api))
        assertEquals("relative_path", RecentScreenshotSource.screenshotPathColumn(29))
        assertTrue(RecentScreenshotSource.looksLikeScreenshot("abc.png", "/storage/emulated/0/Pictures/Screenshots"))
    }

    @Test fun onlyScreenCapturePathsOrNamesMatch() {
        assertTrue(RecentScreenshotSource.looksLikeScreenshot(
            "Screenshot_2026-11-12.png", "Pictures/"))
        assertTrue(RecentScreenshotSource.looksLikeScreenshot(
            "abc.png", "Pictures/Screenshots/"))
        assertTrue(RecentScreenshotSource.looksLikeScreenshot(
            "スクリーンショット.png", "DCIM/"))
        assertFalse(RecentScreenshotSource.looksLikeScreenshot(
            "IMG_1234.jpg", "DCIM/Camera/"))
        assertFalse(RecentScreenshotSource.looksLikeScreenshot(
            "IMG_0012.png", "Pictures/"))
    }
}
