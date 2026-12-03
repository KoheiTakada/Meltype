// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.clipboard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.util.concurrent.Executors

/** パネルの画像プレビュー向けに、長辺が上限以内に収まる 2 のべき乗の縮小率を返す。 */
internal fun computeImageSampleSize(
    width: Int,
    height: Int,
    maxWidth: Int = 800,
    maxHeight: Int = 400,
): Int {
    if (width <= 0 || height <= 0 || maxWidth <= 0 || maxHeight <= 0) return 1
    var sample = 1
    while (width / sample > maxWidth || height / sample > maxHeight) {
        sample *= 2
    }
    return sample
}

/**
 * 履歴カードの画像プレビューを裏のスレッドでデコードし、LruCache で再利用する。
 * UI スレッドでのファイル I/O と BitmapFactory.decodeFile を避ける。
 */
internal object ClipboardImageLoader {
    private const val MAX_CACHE_KB = 8 * 1024
    private val worker = Executors.newFixedThreadPool(2)
    private val handler = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val pending = HashMap<String, MutableList<(Bitmap?) -> Unit>>()

    fun get(key: String): Bitmap? = synchronized(cache) { cache.get(key) }

    fun load(key: String, file: File, callback: (Bitmap?) -> Unit) {
        synchronized(cache) {
            cache.get(key)?.let { callback(it); return }
            pending[key]?.let { it.add(callback); return }
            pending[key] = mutableListOf(callback)
        }
        worker.execute {
            val bitmap = decode(file)
            val callbacks = synchronized(cache) {
                if (bitmap != null) cache.put(key, bitmap)
                pending.remove(key).orEmpty()
            }
            handler.post { callbacks.forEach { it(bitmap) } }
        }
    }

    private fun decode(file: File): Bitmap? {
        if (!file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val sample = computeImageSampleSize(bounds.outWidth, bounds.outHeight)
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
            })
        }.getOrNull()
    }
}
