// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Diagnostics;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Media;
using FluentAvalonia.Styling;
using Meltype.Config;
using Meltype.Diagnostics;

namespace Meltype.SettingsApp;

internal static class Program
{
    [STAThread]
    public static int Main(string[] args)
    {
        // OS の設定 (GNOME の入力ソースなど) から開くと、標準エラー出力はどこにも残らない
        AppDomain.CurrentDomain.UnhandledException += (_, e) =>
            CrashLog.Write($"Meltype の設定 {ProjectInfo.WithCommit(ProjectInfo.CoreVersion)}", e.ExceptionObject);
        if (EnabledCommand.Run(args) is { } exitCode) return exitCode;
        FamilylessFonts.Exclude();
        // --setup <setup.exe> <setup.exe の引数>: インストールのウィザード (setup.exe が一時フォルダーに展開したこの exe を起動する)
        var setup = OperatingSystem.IsWindows() ? SetupWindow.FromArgs(args) : null;
        var start = StartScreen.Parse(args);
        if (OperatingSystem.IsWindows() && setup is null && RunningWindow.Show(start)) return 0;
        return AppBuilder.Configure(() => new App(setup, start)).UsePlatformDetect()
            .With(new FontManagerOptions { DefaultFamilyName = JapaneseFont() })
            .StartWithClassicDesktopLifetime(args);
    }

    /// <summary>
    /// 画面の既定のフォント。日本語のフォントにする: OS の既定のフォントに漢字が無いと、Avalonia は代わりに中国語の字形のフォントで漢字を描くことがある。
    /// Linux は入っているフォントが PC ごとに違うので、fontconfig に日本語のゴシックを聞く。
    /// </summary>
    private static string JapaneseFont()
    {
        if (OperatingSystem.IsWindows()) return "Yu Gothic UI";
        if (OperatingSystem.IsMacOS()) return "Hiragino Sans";
        try
        {
            using var match = Process.Start(new ProcessStartInfo("fc-match", ["--format=%{family[0]}", "sans-serif:lang=ja"]) { RedirectStandardOutput = true })!;
            var family = match.StandardOutput.ReadToEnd().Trim();
            match.WaitForExit();
            if (family.Length > 0) return family;
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // fc-match が無い (fontconfig の道具が入っていない)
        }
        return "Noto Sans CJK JP";
    }
}

/// <summary>見た目は WinUI 3 の Fluent 2 (FluentAvalonia) に、Meltype の色と丸い角を重ねる (<see cref="MeltypeTheme"/>)。ライト / ダークは OS に合わせる。</summary>
/// <param name="setup">インストールのウィザードを出すなら、その窓を作るもの (null なら設定アプリ)。</param>
/// <param name="start">設定アプリが最初に出す画面。</param>
internal sealed class App(Func<Window>? setup, StartScreen start) : Application
{
    public override void Initialize()
    {
        Name = "Meltype";
        // UseSystemFontOnWindows: 既定のフォントを Segoe UI にしない (Segoe UI に漢字が無い。JapaneseFont を参照)
        // ワークアラウンド: FluentAvalonia 3.1.0 は、PreferSystemTheme・PreferUserAccentColor で Linux の OS の設定を gsettings で読み、gsettings が無いと起動時に例外を投げる (GUI の無い環境など)。
        // ライト / ダークは Avalonia の既定 (RequestedThemeVariant = Default) で OS に合わせる。アクセントの色は OS ではなく Meltype の水色にする
        Styles.Add(new FluentAvaloniaTheme { UseSystemFontOnWindows = false, CustomAccentColor = MeltypeTheme.Brand });
        MeltypeTheme.Apply(this);
    }

    public override void OnFrameworkInitializationCompleted()
    {
        // ウィザードは一時フォルダーに展開した設定アプリで動くので、隣に Meltype.exe は無い
        if (setup is not null)
        {
            if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime lifetime) lifetime.MainWindow = setup();
            base.OnFrameworkInitializationCompleted();
            return;
        }
        if (OperatingSystem.IsWindows())
        {
            WindowsCards.StartMeltype();
            WindowsCards.CloseWithMeltype();
        }
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop) desktop.MainWindow = new MainWindow(start);
        base.OnFrameworkInitializationCompleted();
    }
}
