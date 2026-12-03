// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 KoheiTakada
package app.meltype.keyboard.clipboard

import android.content.ClipData
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.webkit.URLUtil
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/** A clip is retained for the configured duration from its most recent copy. */
data class HistoryClip(
    val id: Long,
    val kind: String,
    val text: String,
    val html: String?,
    val mime: String,
    val fileName: String?,
    val storedName: String?,
    val createdAt: Long,
    val sourcePackage: String? = null,
) {
    val isMedia: Boolean get() = kind == "image" || kind == "file"

    internal fun isRetained(nowMs: Long, retentionMs: Long): Boolean = createdAt >= nowMs - retentionMs
}

/** DB スキーマの版上げで実行する SQL 文を順に返す。 */
internal fun clipboardSchemaMigrationStatements(oldVersion: Int, newVersion: Int): List<String> {
    val statements = ArrayList<String>()
    if (oldVersion < 2 && newVersion >= 2) {
        statements += "ALTER TABLE clips ADD COLUMN source_package TEXT"
    }
    return statements
}

/**
 * Private, non-backed-up SQLite history and owned copies of media.
 * Never persist third-party content:// URIs: their read grants can expire.
 * Call from a background thread.
 */
class ClipboardHistoryStore(private val app: Context) :
    SQLiteOpenHelper(app, DATABASE, null, SCHEMA_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE clips (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, " +
                "text TEXT NOT NULL, html TEXT, mime TEXT NOT NULL, " +
                "file_name TEXT, stored_name TEXT, created_at INTEGER NOT NULL, " +
                "fingerprint TEXT NOT NULL UNIQUE, source_package TEXT)"
        )
        db.execSQL("CREATE INDEX clips_by_time ON clips(created_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (sql in clipboardSchemaMigrationStatements(oldVersion, newVersion)) {
            db.execSQL(sql)
        }
    }

    /** The marker is set by password managers and other privacy-aware apps. */
    fun isSensitive(clip: ClipData): Boolean =
        clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true

    fun capture(
        clip: ClipData,
        observedAtMs: Long? = null,
        sourcePackage: String? = null,
        resolveContentProvider: Boolean = true,
        canWrite: () -> Boolean,
    ): Boolean {
        if (isSensitive(clip)) return false
        // Android's clipboard timestamp is the moment of copying, NOT the moment
        // the IME observes the clipboard again after opening or changing fields.
        // Do not renew the five-minute suggestion window during an ordinary refocus.
        val now = System.currentTimeMillis()
        val copiedAt = (observedAtMs ?: clip.description.timestamp)
            .takeIf { it in 1L..now } ?: now
        var saved = false
        for (index in 0 until minOf(clip.itemCount, 8)) {
            if (!canWrite()) break
            val item = clip.getItemAt(index)
            val uri = item.uri
            val resolvedSource = sourcePackage?.takeIf { it.isNotBlank() }
                ?: if (resolveContentProvider) contentProviderPackage(uri) else null
            if (uri?.scheme == "https" || uri?.scheme == "http") {
                val url = uri.toString().take(MAX_TEXT)
                val id = insert(
                    "link", url, null, "text/plain", null, null,
                    "link:" + sha256(url.toByteArray()), copiedAt, resolvedSource, canWrite,
                )
                saved = saved || id != null
                continue
            }
            val type = uri?.let { runCatching { app.contentResolver.getType(it) }.getOrNull() }
                ?: (0 until clip.description.mimeTypeCount)
                    .map { clip.description.getMimeType(it) }
                    .firstOrNull { it.startsWith("image/") || it.startsWith("application/") || it == "text/plain" }
                ?: if (uri?.scheme == "content" || uri?.scheme == "file") "application/octet-stream" else null
            if (uri != null && type != null) {
                val kind = if (type.startsWith("image/")) "image" else "file"
                val name = uri.lastPathSegment?.takeLast(100) ?: kind
                val stored = copyToPrivateFile(uri)
                if (stored != null) {
                    var id: Long? = null
                    try {
                        val hash = sha256(stored.readBytes())
                        id = insert(kind, name, null, type, name, stored.name, kind + ":" + hash,
                            copiedAt, resolvedSource, canWrite)
                        saved = saved || id != null
                    } finally {
                        if (id == null) stored.delete()
                    }
                    continue
                }
            }
            val plain = item.text?.toString() ?: continue
            if (plain.isBlank()) continue
            val html = item.htmlText
            val kind = when {
                URLUtil.isNetworkUrl(plain.trim()) -> "link"
                !html.isNullOrBlank() -> "rich"
                else -> "text"
            }
            val content = plain.take(MAX_TEXT)
            val fingerprint = kind + ":" + sha256((if (html == null) content else content + "\u0000" + html.take(MAX_TEXT)).toByteArray())
            val id = insert(kind, content, html?.take(MAX_TEXT), "text/plain", null, null, fingerprint,
                copiedAt, resolvedSource, canWrite)
            saved = saved || id != null
        }
        if (saved) prune()
        return saved
    }

    fun saveText(value: String, sourcePackage: String? = null, canWrite: () -> Boolean): Long? {
        if (value.isBlank()) return null
        val kind = if (URLUtil.isNetworkUrl(value.trim())) "link" else "text"
        val id = insert(
            kind, value.take(MAX_TEXT), null, "text/plain", null, null,
            kind + ":" + sha256(value.take(MAX_TEXT).toByteArray()),
            sourcePackage = sourcePackage?.takeIf { it.isNotBlank() },
            canWrite = canWrite,
        )
        if (id != null) prune()
        return id
    }

    private fun contentProviderPackage(uri: Uri?): String? {
        if (uri?.scheme != "content") return null
        val authority = uri.authority?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { app.packageManager.resolveContentProvider(authority, 0)?.packageName }
            .getOrNull()
            ?.takeIf { it.isNotBlank() && it != app.packageName }
    }

    private fun insert(
        kind: String, text: String, html: String?, mime: String,
        fileName: String?, storedName: String?, fingerprint: String,
        copiedAt: Long = System.currentTimeMillis(),
        sourcePackage: String? = null,
        canWrite: () -> Boolean,
    ): Long? {
        if (!canWrite()) return null
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.rawQuery(
                "SELECT id, stored_name FROM clips WHERE fingerprint = ?", arrayOf(fingerprint)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    val oldName = cursor.getString(1)
                    // Keep existing IDs: editors may still hold a URI grant to this row.
                    if (storedName != null && oldName != storedName) ownedFile(storedName)?.delete()
                    val updated = android.content.ContentValues().apply {
                        put("created_at", copiedAt)
                        if (sourcePackage != null) put("source_package", sourcePackage)
                    }
                    db.update("clips", updated, "id = ?", arrayOf(id.toString()))
                    if (!canWrite()) return null
                    db.setTransactionSuccessful()
                    return id
                }
            }
            val values = android.content.ContentValues().apply {
                put("kind", kind)
                put("text", text)
                put("html", html)
                put("mime", mime)
                put("file_name", fileName)
                put("stored_name", storedName)
                put("created_at", copiedAt)
                put("fingerprint", fingerprint)
                put("source_package", sourcePackage)
            }
            val id = db.insertOrThrow("clips", null, values)
            // URI の取得や SQLite のロック待ちの間に許可を取り消した場合は書き込みを戻す。
            if (!canWrite()) return null
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    /** 既存インストールからの自動移行判定用に、期限を問わず履歴が 1 件以上あるか調べる。 */
    fun hasAnyClips(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM clips LIMIT 1", null).use { it.moveToFirst() }

    /** 書き込みロックを避けるため物理削除は行わず、期限内の行だけを読む。 */
    fun list(nowMs: Long = System.currentTimeMillis()): List<HistoryClip> {
        val cutoff = (nowMs - ClipboardRetention.millis(app)).toString()
        val result = ArrayList<HistoryClip>()
        readableDatabase.rawQuery(
            "SELECT id, kind, text, html, mime, file_name, stored_name, created_at, source_package " +
                "FROM clips WHERE created_at >= ? ORDER BY created_at DESC, id DESC",
            arrayOf(cutoff),
        ).use { c ->
            while (c.moveToNext()) {
                result += HistoryClip(
                    c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(4), c.getString(5), c.getString(6), c.getLong(7), c.getString(8),
                )
            }
        }
        return result
    }

    fun get(id: Long): HistoryClip? =
        readableDatabase.rawQuery(
            "SELECT id, kind, text, html, mime, file_name, stored_name, created_at, source_package " +
                "FROM clips WHERE id = ? AND created_at >= ?",
            arrayOf(id.toString(), (System.currentTimeMillis() - ClipboardRetention.millis(app)).toString()),
        ).use { c ->
            if (!c.moveToFirst()) null else HistoryClip(
                c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                c.getString(4), c.getString(5), c.getString(6), c.getLong(7), c.getString(8),
            )
        }

    fun edit(id: Long, value: String, canWrite: () -> Boolean): Boolean {
        if (!canWrite()) return false
        val previous = get(id) ?: return false
        if (previous.isMedia || value.isBlank()) return false
        val kind = if (URLUtil.isNetworkUrl(value.trim())) "link" else "text"
        val values = android.content.ContentValues().apply {
            put("text", value.take(MAX_TEXT))
            putNull("html")
            put("kind", kind)
            put("mime", "text/plain")
            put("fingerprint", kind + ":" + sha256(value.take(MAX_TEXT).toByteArray()))
        }
        return runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                if (!canWrite() || db.update("clips", values, "id = ?", arrayOf(id.toString())) == 0 ||
                    !canWrite()) return false
                db.setTransactionSuccessful()
                true
            } finally {
                db.endTransaction()
            }
        }.getOrDefault(false)
    }

    fun delete(id: Long) {
        get(id)?.storedName?.let { ownedFile(it)?.delete() }
        writableDatabase.delete("clips", "id = ?", arrayOf(id.toString()))
    }

    /** Expired media are removed with the rows; no clipboard data is exported or backed up. */
    fun prune() {
        val db = writableDatabase
        val cutoff = (System.currentTimeMillis() - ClipboardRetention.millis(app)).toString()
        db.rawQuery("SELECT stored_name FROM clips WHERE created_at < ?", arrayOf(cutoff)).use { c ->
            while (c.moveToNext()) c.getString(0)?.let { ownedFile(it)?.delete() }
        }
        db.delete("clips", "created_at < ?", arrayOf(cutoff))
    }

    fun mediaFile(clip: HistoryClip): File? =
        clip.storedName?.let(::ownedFile)?.takeIf { it.isFile }

    private fun ownedFile(name: String): File? {
        if (!name.matches(Regex("[a-f0-9-]{36}"))) return null
        return File(File(app.noBackupFilesDir, "clipboard-media"), name)
    }

    private fun copyToPrivateFile(uri: Uri): File? {
        val dir = File(app.noBackupFilesDir, "clipboard-media")
        if (!dir.exists() && !dir.mkdirs()) return null
        val target = File(dir, UUID.randomUUID().toString())
        try {
            val source = app.contentResolver.openInputStream(uri) ?: return null
            source.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_MEDIA_BYTES) throw IOException("Clipboard media too large")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (target.length() == 0L) throw IOException("Empty clipboard media")
            return target
        } catch (_: Exception) {
            target.delete()
            return null
        }
    }

    companion object {
        internal const val DATABASE = "clipboard_history.db"
        const val SCHEMA_VERSION = 2
        const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000
        const val MAX_TEXT = 200_000
        const val MAX_MEDIA_BYTES = 16L * 1024 * 1024

        private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
