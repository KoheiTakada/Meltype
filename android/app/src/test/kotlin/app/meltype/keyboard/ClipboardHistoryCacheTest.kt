// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard

import app.meltype.keyboard.clipboard.CLIPBOARD_LIST_TOP_MARGIN_DP
import app.meltype.keyboard.clipboard.ClipboardHistoryCache
import app.meltype.keyboard.clipboard.ClipboardPanelDisplayState
import app.meltype.keyboard.clipboard.ClipboardPanelUpdate
import app.meltype.keyboard.clipboard.HistoryClip
import app.meltype.keyboard.clipboard.clipboardListTopMarginPx
import app.meltype.keyboard.clipboard.computeImageSampleSize
import app.meltype.keyboard.view.KeyboardHeights
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipboardHistoryCacheTest {
    private fun clip(id: Long, text: String, sourcePackage: String? = null) = HistoryClip(
        id = id,
        kind = "text",
        text = text,
        html = null,
        mime = "text/plain",
        fileName = null,
        storedName = null,
        createdAt = 1_700_000_000_000L + id,
        sourcePackage = sourcePackage,
    )

    @Test fun cacheStartsEmptyAndStoresDefensiveSnapshot() {
        val cache = ClipboardHistoryCache()
        assertNull(cache.snapshot())

        val source = mutableListOf(clip(1, "hello", "com.android.chrome"))
        val stored = cache.replace(source)
        source.add(clip(2, "mutated"))

        assertEquals(listOf(clip(1, "hello", "com.android.chrome")), stored)
        assertEquals(listOf(clip(1, "hello", "com.android.chrome")), cache.snapshot())
    }

    @Test fun panelDisplayStateHandlesLoadingImmediateCacheAndSwrDiff() {
        val state = ClipboardPanelDisplayState()

        // 起動直後の未到達時だけ読み込み表示を出し、重複通知では再構築しない。
        assertEquals(ClipboardPanelUpdate.SHOW_LOADING, state.transition(null))
        assertEquals(ClipboardPanelUpdate.NO_CHANGE, state.transition(null))

        val initial = listOf(clip(1, "first", "com.example.browser"))
        assertEquals(ClipboardPanelUpdate.REBUILD, state.transition(initial))

        // 閉じても破棄せず再オープン・SWR 同一結果時は相対時刻のみ更新する。
        assertEquals(ClipboardPanelUpdate.REFRESH_TIME_ONLY, state.transition(initial.toList()))

        // 外部編集やコピー元変更を SWR が検知したら再構築する。
        val edited = listOf(clip(1, "first (edited)", "com.example.browser"))
        assertEquals(ClipboardPanelUpdate.REBUILD, state.transition(edited))

        // 空結果を受け取って初めて空表示へ遷移する。
        assertEquals(ClipboardPanelUpdate.REBUILD, state.transition(emptyList()))
        assertEquals(ClipboardPanelUpdate.REFRESH_TIME_ONLY, state.transition(emptyList()))
    }

    @Test fun recreatedPanelRebuildsImmediatelyFromWarmCache() {
        val cache = ClipboardHistoryCache()
        val items = listOf(clip(1, "cached"))
        cache.replace(items)

        // テーマ切替などで View を作り直した直後でも、キャッシュがあれば初回から REBUILD できる。
        val freshPanel = ClipboardPanelDisplayState()
        assertEquals(ClipboardPanelUpdate.REBUILD, freshPanel.transition(cache.snapshot()))
        assertEquals(items, freshPanel.clips)
    }

    @Test fun imageSampleSizeBoundsDimensionsToPowerOfTwo() {
        assertEquals(1, computeImageSampleSize(800, 400))
        assertEquals(2, computeImageSampleSize(1200, 600))
        assertEquals(4, computeImageSampleSize(1600, 900))
        assertEquals(4, computeImageSampleSize(3200, 1600))
        assertEquals(1, computeImageSampleSize(0, 0))
    }

    @Test fun listTopMarginIsCompactAcrossDensitiesAndOrientations() {
        assertTrue(CLIPBOARD_LIST_TOP_MARGIN_DP in 4..6)
        assertEquals(5, clipboardListTopMarginPx(1.0f))
        assertEquals(13, clipboardListTopMarginPx(2.625f))
        assertEquals(15, clipboardListTopMarginPx(3.0f))

        val portrait = KeyboardHeights.forViewport(411f, 914f)
        val landscape = KeyboardHeights.forViewport(914f, 411f)
        assertTrue(CLIPBOARD_LIST_TOP_MARGIN_DP < portrait.topDp)
        assertTrue(CLIPBOARD_LIST_TOP_MARGIN_DP < landscape.topDp)
    }
}
