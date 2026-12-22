// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

namespace Meltype;

/// <summary>Meltype.exe の起動の引数。</summary>
internal abstract record StartupCommand
{
    private StartupCommand() { }

    /// <summary>入力を始めて常駐する。</summary>
    public sealed record Start : StartupCommand;

    /// <summary>版だけを出して終わる (フック・UI は起動しない)。</summary>
    public sealed record ShowVersion : StartupCommand;

    /// <summary>キーボードフックを掛けずに、主な機能が動くかだけを確かめる。</summary>
    public sealed record RunSelfTest(string? ResultFile) : StartupCommand;

    /// <summary>
    /// このフォルダーの Meltype を終了させる (インストール・アンインストールと設定アプリ用。管理者として動いていても止められる)。
    /// 終了コードは <see cref="AppSignal.ExitResult"/>。
    /// </summary>
    public sealed record Exit : StartupCommand;

    /// <summary>
    /// 一時停止・再開する (AutoHotkey などから呼ぶ)。
    /// config.json だけを変え、動いている Meltype が読み直す。動いていなければ、次に起動したときの状態になる。
    /// </summary>
    public sealed record Pause : StartupCommand;

    /// <inheritdoc cref="Pause"/>
    public sealed record Resume : StartupCommand;

    /// <inheritdoc cref="Pause"/>
    public sealed record TogglePause : StartupCommand;

    public static StartupCommand Parse(string[] args) => args switch
    {
        ["--version", ..] => new ShowVersion(),
        ["--selftest", .. var rest] => new RunSelfTest(rest.FirstOrDefault()),
        ["--exit", ..] => new Exit(),
        ["--pause", ..] => new Pause(),
        ["--resume", ..] => new Resume(),
        ["--toggle-pause", ..] => new TogglePause(),
        _ => new Start(),
    };
}
