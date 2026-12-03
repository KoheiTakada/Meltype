// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
package app.meltype.keyboard.clipboard

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process

/** クリップボード取得の許可状態。 */
internal enum class ClipboardAccessState {
    /** クリップボードへのアクセスが許可されており、取得・表示できる。 */
    ALLOWED,

    /** アプリ内の設定でクリップボードへのアクセスが未許可（OFF）。 */
    APP_DISABLED,

    /** OS の制限 (READ_CLIPBOARD 拒否や SecurityException) により取得できない。 */
    OS_DENIED,
}

/** アプリ内設定と OS の判定から、現在のクリップボード許可状態を決める純粋関数。 */
internal fun resolveClipboardAccessState(
    appEnabled: Boolean,
    osAllowed: Boolean,
    securityExceptionObserved: Boolean,
): ClipboardAccessState = when {
    !appEnabled -> ClipboardAccessState.APP_DISABLED
    !osAllowed || securityExceptionObserved -> ClipboardAccessState.OS_DENIED
    else -> ClipboardAccessState.ALLOWED
}

/**
 * クリップボード履歴へのアクセス可否（アプリ内許可と OS の READ_CLIPBOARD 状態）を管理する。
 * Android にはクリップボード専用の実行時権限が無いため、アプリ内設定と AppOps/SecurityException の両方を扱う。
 */
object ClipboardAccess {
    private const val PREFS = "clipboard_settings"
    private const val KEY_ACCESS_ALLOWED = "access_allowed"
    private const val OPSTR_READ_CLIPBOARD = "android:read_clipboard"

    fun isEnabledInApp(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ACCESS_ALLOWED, true)

    fun setEnabledInApp(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACCESS_ALLOWED, enabled).apply()
    }

    /** OS 側で READ_CLIPBOARD が明示的に拒否/無視されていないか確認する。判定不能時は許可扱いとする。 */
    fun isOsAccessAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return true
        return runCatching {
            @Suppress("DEPRECATION")
            val mode = appOps.unsafeCheckOpNoThrow(OPSTR_READ_CLIPBOARD, Process.myUid(), context.packageName)
            mode != AppOpsManager.MODE_IGNORED && mode != AppOpsManager.MODE_ERRORED
        }.getOrDefault(true)
    }

    internal fun currentState(context: Context, securityExceptionObserved: Boolean): ClipboardAccessState =
        resolveClipboardAccessState(
            appEnabled = isEnabledInApp(context),
            osAllowed = isOsAccessAllowed(context),
            securityExceptionObserved = securityExceptionObserved,
        )
}
