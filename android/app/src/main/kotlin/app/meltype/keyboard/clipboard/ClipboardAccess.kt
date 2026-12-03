// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.clipboard

import android.app.AppOpsManager
import android.content.Context
import android.database.SQLException
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.util.concurrent.Executors

internal enum class ClipboardAccessState {
    INITIALIZING,
    APP_DISABLED,
    OS_DENIED,
    ALLOWED,
}

internal fun resolveClipboardAccessState(
    appEnabled: Boolean?,
    osAllowed: Boolean,
    securityExceptionObserved: Boolean,
): ClipboardAccessState = when {
    appEnabled == null -> ClipboardAccessState.INITIALIZING
    !appEnabled -> ClipboardAccessState.APP_DISABLED
    !osAllowed || securityExceptionObserved -> ClipboardAccessState.OS_DENIED
    else -> ClipboardAccessState.ALLOWED
}

internal data class ClipboardPermissionSnapshot(
    val enabled: Boolean?,
    val generation: Long = 0,
    val enabledAtMs: Long = 0,
    val migrated: Boolean = false,
) {
    fun canObserveCopy(field: ClipboardFieldState?): Boolean =
        enabled != false && field?.canRecord != false

    fun allowsCopy(observed: ClipboardPermissionSnapshot, copiedAtMs: Long): Boolean =
        enabled == true && copiedAtMs >= enabledAtMs &&
            (this === observed || (migrated && observed.enabled == null && generation == observed.generation + 1))

    fun allowsAction(clip: HistoryClip, nowMs: Long, retentionMs: Long): Boolean =
        enabled == true && clip.isRetained(nowMs, retentionMs)
}

/** 設定の保存と世代の更新を同じロックで確定し、DB の照会中に行った明示設定を優先する。 */
internal class ClipboardPermission(initial: Boolean?, private val persist: (Boolean) -> Unit) {
    @Volatile
    var current = ClipboardPermissionSnapshot(initial)
        private set

    @Synchronized
    fun setEnabled(enabled: Boolean, nowMs: Long): Boolean {
        if (current.enabled == enabled) return false
        persist(enabled)
        current = ClipboardPermissionSnapshot(enabled, current.generation + 1, if (enabled) nowMs else 0)
        return true
    }

    @Synchronized
    fun finishMigration(hasExistingClips: Boolean): Boolean {
        if (current.enabled != null) return false
        persist(hasExistingClips)
        current = ClipboardPermissionSnapshot(hasExistingClips, current.generation + 1, migrated = true)
        return true
    }
}

internal fun shouldLaunchPhotoPermissionDialog(hasFullImageAccess: Boolean): Boolean = !hasFullImageAccess

/** Android 9 以前は unsafeCheckOpNoThrow がない。照会できない端末では読み取り時の例外で判定する。 */
internal fun isClipboardAppOpAllowed(
    sdk: Int,
    legacyCheck: () -> Int,
    modernCheck: () -> Int,
    legacyNumericCheck: () -> Int = { throw NoSuchMethodException() },
): Boolean {
    val mode = try {
        if (sdk >= Build.VERSION_CODES.Q) modernCheck() else {
            try {
                legacyCheck()
            } catch (_: IllegalArgumentException) {
                // AOSP 8.x には READ_CLIPBOARD の数値コードしか公開されていない。
                legacyNumericCheck()
            }
        }
    } catch (_: SecurityException) {
        return true
    } catch (_: IllegalArgumentException) {
        return true
    } catch (_: ReflectiveOperationException) {
        return true
    } catch (_: LinkageError) {
        return true
    }
    // READ_CLIPBOARD は別の権限へのフォールバックがなく、ClipboardService は MODE_DEFAULT も拒否する。
    return mode != AppOpsManager.MODE_IGNORED && mode != AppOpsManager.MODE_ERRORED &&
        mode != AppOpsManager.MODE_DEFAULT
}

/** IME と設定画面で同じ許可状態と初回 DB 照会を使う。リスナーの登録・通知はメインスレッドで行う。 */
internal class ClipboardAccess private constructor(private val app: Context) {
    private val prefs = app.getSharedPreferences("clipboard_settings", Context.MODE_PRIVATE)
    private val permission = ClipboardPermission(
        if (prefs.contains(KEY_ACCESS_ALLOWED)) prefs.getBoolean(KEY_ACCESS_ALLOWED, false) else null,
    ) { prefs.edit().putBoolean(KEY_ACCESS_ALLOWED, it).apply() }
    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()
    private val appOps = app.getSystemService(AppOpsManager::class.java)
    private val clipboardNumericOp by lazy {
        val type = AppOpsManager::class.java
        val op = type.getField("OP_READ_CLIPBOARD").getInt(null)
        val check = type.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        op to check
    }
    private var initializationStarted = false

    val current: ClipboardPermissionSnapshot get() = permission.current

    fun addListener(listener: () -> Unit) { listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }

    fun initialize() {
        if (initializationStarted || current.enabled != null) return
        initializationStarted = true
        // コピー通知の処理も同じキューに入る。移行結果が出るまでコピー時の欄と許可を保持する。
        execute {
            val existing = try {
                app.getDatabasePath(ClipboardHistoryStore.DATABASE).exists() &&
                    ClipboardHistoryStore(app).use { it.hasAnyClips() }
            } catch (error: SQLException) {
                Log.w(TAG, "Clipboard history migration: " + error.javaClass.simpleName)
                false
            }
            if (permission.finishMigration(existing)) mainHandler.post { notifyListeners() }
        }
    }

    fun execute(task: () -> Unit) { worker.execute(task) }

    fun setEnabled(enabled: Boolean) {
        if (permission.setEnabled(enabled, System.currentTimeMillis())) notifyListeners()
    }

    private fun notifyListeners() { listeners.toList().forEach { it() } }

    fun watchOsPermission(listener: AppOpsManager.OnOpChangedListener) {
        try {
            appOps?.startWatchingMode(OPSTR_READ_CLIPBOARD, app.packageName, listener)
        } catch (_: SecurityException) {
        } catch (_: IllegalArgumentException) {
        }
    }

    fun stopWatchingOsPermission(listener: AppOpsManager.OnOpChangedListener) {
        appOps?.stopWatchingMode(listener)
    }

    fun isOsAccessAllowed(): Boolean {
        val manager = appOps ?: return true
        val uid = Process.myUid()
        val name = app.packageName
        @Suppress("DEPRECATION")
        return isClipboardAppOpAllowed(
            Build.VERSION.SDK_INT,
            legacyCheck = { manager.checkOpNoThrow(OPSTR_READ_CLIPBOARD, uid, name) },
            modernCheck = { manager.unsafeCheckOpNoThrow(OPSTR_READ_CLIPBOARD, uid, name) },
            legacyNumericCheck = {
                val (op, check) = clipboardNumericOp
                check.invoke(manager, op, uid, name) as Int
            },
        )
    }

    fun state(securityDenied: Boolean): ClipboardAccessState =
        resolveClipboardAccessState(current.enabled, isOsAccessAllowed(), securityDenied)

    companion object {
        private const val TAG = "ClipboardAccess"
        private const val KEY_ACCESS_ALLOWED = "access_allowed"
        private const val OPSTR_READ_CLIPBOARD = "android:read_clipboard"
        @Volatile private var instance: ClipboardAccess? = null

        fun get(context: Context): ClipboardAccess = instance ?: synchronized(this) {
            instance ?: ClipboardAccess(context.applicationContext).also { instance = it }
        }
    }
}
