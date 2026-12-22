// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Diagnostics;
using Meltype.Config;
using Meltype.Diagnostics;
using Meltype.UI;

namespace Meltype;

internal static class Program
{
    [STAThread]
    private static int Main(string[] args) => StartupCommand.Parse(args) switch
    {
        StartupCommand.Start => Start(),
        StartupCommand.ShowVersion => ShowVersion(),
        StartupCommand.RunSelfTest test => SelfTest.Run(test.ResultFile),
        StartupCommand.Exit => (int)AppSignal.SendExit(),
        StartupCommand.Pause => EditSettings(settings => settings.Enabled = false),
        StartupCommand.Resume => EditSettings(settings => settings.Enabled = true),
        StartupCommand.TogglePause => EditSettings(settings => settings.Enabled = !settings.Enabled),
        _ => throw new UnreachableException(),
    };

    private static int ShowVersion()
    {
        // WinExe はコンソールを持たないので、親ターミナル (cmd / PowerShell) に付け直してから書く。
        Native.AttachConsole(0xFFFFFFFF);
        using var writer = new StreamWriter(Console.OpenStandardOutput()) { AutoFlush = true };
        writer.WriteLine($"Meltype {AppInfo.Version}");
        return 0;
    }

    private static int Start()
    {
        // フックを二重に掛けると同じ打鍵を二重に保留・再入力してしまうので、多重起動させない。
        using var mutex = new Mutex(initiallyOwned: true, @"Local\Meltype.SingleInstance", out var createdNew);
        if (!createdNew) return 0;

        // 学習データは確定のたびに書かず、少し後にまとめて書く。終了・ログオフのときに残りを書く
        var saves = new Config.LearningSaves(TimeSpan.FromSeconds(2));
        MeltypeEngine? engine = null;
        ApplicationConfiguration.Initialize();
        Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
        Application.ThreadException += (_, e) => Log.Error($"UI で例外: {e.Exception}");
        AppDomain.CurrentDomain.UnhandledException += (_, e) =>
        {
            Log.Error($"未処理の例外: {e.ExceptionObject}");
            engine?.Runtime.FlushLog();
            WriteCrashLog(e.ExceptionObject);
            saves.FlushAll();
        };
        AppDomain.CurrentDomain.ProcessExit += (_, _) => saves.FlushAll();

        if (!AppPaths.IsPortable) AppPaths.MigrateFromOldName();
        try
        {
            Directory.CreateDirectory(AppPaths.DataDirectory);
        }
        catch (Exception ex)
        {
            MessageBox.Show(
                $"データ保存先を作成できませんでした。保存先に書き込めることを確認してください。\n\n{AppPaths.DataDirectory}\n\n{ex.Message}",
                "Meltype", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
        var state = AppState.Load(AppPaths.StateFile, AppPaths.ConfigFile);
        var settings = Settings.Load(AppPaths.ConfigFile);
        if (!File.Exists(AppPaths.ConfigFile))
        {
            try { settings.Save(AppPaths.ConfigFile); } catch { }
        }

        // 更新して終了する場合も、起動時の更新ログを破棄前に書き出す。
        if (!AppPaths.IsPortable)
        {
            using var startupLog = settings.FileLog ? new LogFile(Ime.MeltypeRuntime.LogFilePath(AppPaths.DataDirectory)) : null;
            if (Updater.ApplyStagedAtStartup(settings.AutoUpdate, settings.UpdatePrerelease)) return 0;
        }

        Microsoft.Win32.SystemEvents.SessionEnding += (_, _) => saves.FlushAll();

        try
        {
            engine = new MeltypeEngine(Ime.MeltypeRuntime.OpenDefault(saves));
            engine.Start();
        }
        catch (Exception ex)
        {
            WriteCrashLog(ex);
            MessageBox.Show($"Meltype を開始できませんでした。\n\n{ex.Message}\n\n詳しい内容: {AppPaths.CrashLogFile}", "Meltype", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }

        // スタートアップのフォルダー・Run の登録 (サインインの後、遅れて起動する) を、すぐ起動するタスクに移す (#283)
        if (!AppPaths.IsPortable) ThreadPool.QueueUserWorkItem(_ => WindowsStartup.MigrateToTask());

        using (engine)
        {
            using var signal = new AppSignal(saves);
            Application.Run(new TrayApplicationContext(engine, state, saves));
        }
        saves.FlushAll();
        return 0;
    }

    /// <summary>config.json を変える。終了コードは、変えられれば 0、config.json を読み書きできなければ 1。</summary>
    private static int EditSettings(Action<Settings> change)
    {
        try
        {
            SettingsFile.EditOnce(AppPaths.ConfigFile, change);
            return 0;
        }
        // 利用者が書いた中身から出る例外は型で分けられない (DataFile)
        catch (Exception ex)
        {
            Native.AttachConsole(0xFFFFFFFF);
            using var writer = new StreamWriter(Console.OpenStandardError()) { AutoFlush = true };
            writer.WriteLine($"{AppPaths.ConfigFile} を変更できませんでした: {ex.Message}");
            return 1;
        }
    }

    private static void WriteCrashLog(object exception) => CrashLog.Write($"Meltype {AppInfo.Version}", exception);
}
