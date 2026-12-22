// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Runtime.InteropServices;
using Meltype.Config;

namespace Meltype.SettingsApp;

/// <summary>
/// --enabled true / false / toggle: 画面を出さずに、「有効にする」(<see cref="Settings.Enabled"/>) を変えて終わる (AutoHotkey などから呼ぶ)。
/// 動いている Meltype は config.json を読み直して反映する。終了コード 0 は、config.json を変えたことだけを表す。
/// </summary>
internal static partial class EnabledCommand
{
    /// <summary>終了コード (起動の引数が --enabled でなければ null)。</summary>
    public static int? Run(string[] args)
    {
        if (args is not ["--enabled", .. var value]) return null;
        if (Parse(value) is not { } change) return Fail($"--enabled に指定できるのは true・false・toggle です。指定: {string.Join(" ", value)}");
        try
        {
            SettingsFile.EditOnce(AppPaths.ConfigFile, settings => settings.Enabled = change(settings.Enabled));
            return 0;
        }
        // 利用者が書いた中身から出る例外は型で分けられない (DataFile)
        catch (Exception ex)
        {
            return Fail($"{AppPaths.ConfigFile} を変更できませんでした: {ex.Message}");
        }
    }

    private static Func<bool, bool>? Parse(string[] value) => value switch
    {
        ["true"] => _ => true,
        ["false"] => _ => false,
        ["toggle"] => enabled => !enabled,
        _ => null,
    };

    private static int Fail(string message)
    {
        // WinExe はコンソールを持たないので、親ターミナル (cmd / PowerShell) に付け直してから書く
        if (OperatingSystem.IsWindows()) AttachConsole(0xFFFFFFFF);
        Console.Error.WriteLine(message);
        return 1;
    }

    [LibraryImport("kernel32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool AttachConsole(uint processId);
}
