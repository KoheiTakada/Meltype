// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Diagnostics;
using Meltype.Conversion.Engines;
using Meltype.Learning;

namespace Meltype.Tests;

/// <summary>Zenzai に書き方を覚えさせるプログラムを、いつ動かすか。</summary>
public static class MeltzenzLearnerTests
{
    /// <summary>count 文の記録があるフォルダー。</summary>
    private static SentenceRecords Records(TempDirectory directory, int count)
    {
        directory.Write("sentences.txt", string.Concat(Enumerable.Repeat("きょう\t今日\t0\n", count)));
        return new SentenceRecords(directory.Path);
    }

    private static Process Run(string windows, string unix) =>
        Process.Start(OperatingSystem.IsWindows() ? new ProcessStartInfo("cmd", $"/c {windows}") { CreateNoWindow = true } : new ProcessStartInfo("sh", ["-c", unix]))!;

    [Fact]
    public static void Starts_OnlyWithEnoughNewSentencesAndWhileQuiet()
    {
        using var directory = new TempDirectory();
        var records = Records(directory, MeltzenzLearner.Batch * 2 - 1);
        var (started, quiet) = (0, false);
        using var learner = new MeltzenzLearner(() => { started++; return null; }, records, () => quiet);
        learner.Tick();
        Assert.Equal(0, started, "打っている間・ゲーム中・設定が OFF の間は動かさない");
        quiet = true;
        learner.Tick();
        Assert.Equal(1, started);
        directory.Write($"{MeltzenzLearner.Batch}-aaaa.lora", "");
        records.Refresh();
        learner.Tick();
        Assert.Equal(1, started, "まだ学んでいない文がたまるまで動かさない");
    }

    [Fact]
    public static void Running_StopsWhenNoLongerQuiet()
    {
        using var directory = new TempDirectory();
        var quiet = true;
        using var program = Run("ping -n 60 127.0.0.1", "sleep 60");
        using var learner = new MeltzenzLearner(() => Process.GetProcessById(program.Id), Records(directory, MeltzenzLearner.Batch), () => quiet);
        learner.Tick();
        learner.Tick();
        Assert.True(!program.HasExited, "学んでいる間は続ける");
        quiet = false;
        learner.Tick();
        Assert.True(program.WaitForExit(10000), "打ち始めた・ゲームを始めたら止める");
    }

    [Fact]
    public static void Finished_ItsResultIsUsedAtOnce()
    {
        using var directory = new TempDirectory();
        var records = Records(directory, MeltzenzLearner.Batch);
        var started = new List<Process>();
        using var learner = new MeltzenzLearner(() => { started.Add(Run("exit 0", "exit 0")); return started[^1]; }, records, () => true);
        learner.Tick();
        Assert.True(started.Single().WaitForExit(10000));
        directory.Write($"{MeltzenzLearner.Batch}-aaaa.lora", "");
        learner.Tick();
        Assert.Equal(MeltzenzLearner.Batch, records.Learned?.Count);
        Assert.Single(started);
    }

    [Fact]
    public static void Failure_IsNotRepeated()
    {
        using var directory = new TempDirectory();
        var started = new List<Process>();
        using var learner = new MeltzenzLearner(() => { started.Add(Run("exit 3", "exit 3")); return started[^1]; }, Records(directory, MeltzenzLearner.Batch), () => true);
        learner.Tick();
        Assert.True(started.Single().WaitForExit(10000));
        learner.Tick();
        learner.Tick();
        Assert.Single(started);
    }
}
