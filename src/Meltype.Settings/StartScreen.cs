// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

namespace Meltype.SettingsApp;

/// <summary>設定アプリの起動の引数で選ぶ、最初に出す画面。インストールのウィザード (--setup) は <see cref="SetupWindow.FromArgs"/>。</summary>
internal abstract record StartScreen
{
    private StartScreen() { }

    public sealed record Home : StartScreen;

    public sealed record UserDictionary : StartScreen;

    /// <summary>引数が違う (--help も含む)。使える引数の一覧を出す。</summary>
    public sealed record UnknownArguments(string Given) : StartScreen;

    /// <summary>更新したあとの初めての起動で、Meltype.exe (Windows) と入力している Meltype (Mac・IBus・fcitx5) がリリースノートを出させる。</summary>
    public sealed record ReleaseNotes : StartScreen;

    /// <summary>初めて起動したときに、Meltype.exe (Windows) と入力している Meltype (Mac・IBus・fcitx5) が使い方を出させる。</summary>
    public sealed record Welcome : StartScreen;

    public static StartScreen Parse(string[] args) => args switch
    {
        [] => new Home(),
        // ページ名は利用者がスクリプトに書くので、画面の見出し (Title) を変えても変えない
        ["--page", "user-dictionary"] => new UserDictionary(),
        ["--release-notes"] => new ReleaseNotes(),
        ["--welcome"] => new Welcome(),
        _ => new UnknownArguments(string.Join(" ", args)),
    };
}
