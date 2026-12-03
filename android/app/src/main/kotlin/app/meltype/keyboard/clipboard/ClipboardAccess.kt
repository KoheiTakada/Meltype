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
 * 初回起動時のアプリ内許可判定（案 B）。
 * 明示的な設定がまだ無い場合、既存履歴があれば自動移行で許可 ON、新規（0 件）は未許可 OFF とする。
 */
internal fun resolveInitialClipboardAccess(
    explicitPreference: Boolean?,
    hasExistingClips: Boolean,
): Boolean = explicitPreference ?: hasExistingClips

/** 青い許可ボタンから写真権限ダイアログを同時に要求すべきか判定する純粋関数。 */
internal fun shouldLaunchPhotoPermissionDialog(
    hasFullImageAccess: Boolean,
): Boolean = !hasFullImageAccess

/**
 * クリップボード履歴へのアクセス可否（アプリ内許可と OS の READ_CLIPBOARD 状態）を管理する。
 * Android にはクリップボード専用の実行時権限が無いため、アプリ内設定と AppOps/SecurityException の両方を扱う。
 */
object ClipboardAccess {
    private const val PREFS = "clipboard_settings"
    private const val KEY_ACCESS_ALLOWED = "access_allowed"
    private const val OPSTR_READ_CLIPBOARD = "android:read_clipboard"

    fun hasExplicitPreference(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_ACCESS_ALLOWED)

    fun isEnabledInApp(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ACCESS_ALLOWED, false)

    fun setEnabledInApp(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACCESS_ALLOWED, enabled).apply()
    }

    /**
     * 設定未保存の初回だけ既存 DB の有無を確認し、既存クリップがあれば自動許可 ON へ移行する。
     * DB ファイル自体が無い新規インストールでは DB を開かず未許可のまま確定する。
     */
    fun migrateExistingHistoryIfNeeded(context: Context, hasExistingClips: () -> Boolean): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val explicit = if (prefs.contains(KEY_ACCESS_ALLOWED)) {
            prefs.getBoolean(KEY_ACCESS_ALLOWED, false)
        } else null
        if (explicit != null) return explicit
        val resolved = resolveInitialClipboardAccess(explicitPreference = null, hasExistingClips = hasExistingClips())
        setEnabledInApp(context, resolved)
        return resolved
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
