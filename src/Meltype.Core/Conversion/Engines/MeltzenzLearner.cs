// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Diagnostics;
using Meltype.Learning;

namespace Meltype.Conversion.Engines;

/// <summary>
/// Meltzenz: 確定した文の記録 (<see cref="SentenceRecords"/>) で、Zenzai に利用者の書き方を学ばせる。
/// 学ぶのは別のプログラム (meltzenz) で、記録のフォルダーを渡すと、まだ学んでいない文を順に学んで結果 (<see cref="LearnedWeights"/>) を書いて終わる。
/// 学ぶ間は 1 GB 近いメモリを使うので、動かし続けず、文がたまって quiet のときだけ動かす。
/// </summary>
/// <param name="start">学ぶプログラムを始める (Meltype では <see cref="Start"/>)。</param>
/// <param name="records">確定した文の記録。</param>
/// <param name="quiet">学んでよいか (設定が ON で、しばらく打っていなくて、ゲームも動いていない)。</param>
internal sealed class MeltzenzLearner(Func<Process?> start, SentenceRecords records, Func<bool> quiet) : IDisposable
{
    /// <summary>まとめて学ぶ文の数。プログラムを始めるのに数秒かかるので、1 文ずつは動かさない。</summary>
    internal const int Batch = 50;

    // Tick (タイマーのスレッド) と Dispose で使う
    private readonly object _gate = new();
    private Process? _running;
    // 学べなかった・終わった (Meltype を起動し直すまで動かさない)
    private bool _stopped;

    /// <summary>数秒ごとに呼ぶ。学ぶ文がたまっていれば始め、学んでいる間に打ち始めた・ゲームを始めたら止める (学び終えた分は残り、次に続きから学ぶ)。</summary>
    public void Tick()
    {
        lock (_gate)
        {
            if (_running is { HasExited: true, ExitCode: var code })
            {
                _running.Dispose();
                _running = null;
                if (code == 0)
                {
                    // 新しい結果をすぐ使う (見直さないと、学び終えた文をまだ学んでいないと数えて、もう一度動かす)
                    records.Refresh();
                }
                else
                {
                    // 同じ記録でまた失敗するので、繰り返さない
                    _stopped = true;
                    Diagnostics.Log.Warn($"Zenzai に書き方を覚えさせるプログラムが失敗しました (終了コード {code})。Meltype を起動し直すまで動かしません");
                }
            }
            if (_running is not null)
            {
                if (!quiet()) Stop();
            }
            else if (!_stopped && records.Count - (records.Learned?.Count ?? 0) >= Batch && quiet())
            {
                _running = start();
            }
        }
    }

    public void Dispose()
    {
        lock (_gate)
        {
            _stopped = true;
            Stop();
        }
    }

    private void Stop()
    {
        if (_running is null) return;
        ZenzaiConverter.Kill(_running);
        _running.Dispose();
        _running = null;
    }

    /// <summary>同梱の学ぶプログラムの場所。</summary>
    internal static string ProgramPath(string baseDirectory) =>
        Path.Combine(baseDirectory, "meltzenz", OperatingSystem.IsWindows() ? "meltzenz.exe" : "meltzenz");

    /// <summary>学ぶプログラムを始める。始められなければ null。</summary>
    internal static Process? Start(string program, string recordsDirectory)
    {
        if (!File.Exists(program)) return null;
        try
        {
            var process = Process.Start(new ProcessStartInfo(program) { ArgumentList = { recordsDirectory }, UseShellExecute = false, CreateNoWindow = true });
            if (process is null) return null;
            ZenzaiConverter.BindToThisProcess(process);
            return process;
        }
        catch (Exception ex) when (ex is System.ComponentModel.Win32Exception or InvalidOperationException)
        {
            Diagnostics.Log.Warn($"Zenzai に書き方を覚えさせるプログラムを始められませんでした: {ex.Message}");
            return null;
        }
    }
}
