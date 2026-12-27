// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Config;
using Meltype.Learning;

namespace Meltype.Tests;

/// <summary>Zenzai に書き方を覚えさせるための、確定した文の記録。</summary>
public static class SentenceRecordsTests
{
    private static string[] Sentences(TempDirectory directory) =>
        !File.Exists(directory.File("sentences.txt")) ? [] : [.. File.ReadAllLines(directory.File("sentences.txt")).Select(line => line[..line.LastIndexOf('\t')])];

    [Fact]
    public static void Remember_KeepsEveryJapaneseSentenceInOrder()
    {
        using var directory = new TempDirectory();
        var records = new SentenceRecords(directory.Path);
        records.Remember("きょうはいいてんき", "今日はいい天気");
        records.Remember("ありがとう", "ありがとう"); // かなで書く好みも覚える
        records.Remember("きょうはいいてんき", "今日はいい天気"); // 確定するたびに 1 回学ぶ
        records.Remember("pythonをつかう", "Pythonを使う"); // 英単語は訳して聞くので、読みと文が対にならない
        records.Remember("まいくろそふと", "Ｍｉｃｒｏｓｏｆｔ");
        records.Remember("123", "123");
        records.Remember("きょう\n", "今日\n");
        Assert.Equal(["きょうはいいてんき\t今日はいい天気", "ありがとう\tありがとう", "きょうはいいてんき\t今日はいい天気"], Sentences(directory));
        Assert.Equal(3, records.Count);
        Assert.Equal(3, new SentenceRecords(directory.Path).Count);
    }

    [Fact]
    public static void Learned_IsTheNewestResult()
    {
        using var directory = new TempDirectory();
        var records = new SentenceRecords(directory.Path);
        Assert.Null(records.Learned);
        directory.Write("50-aaaa.lora", "");
        directory.Write("100-bbbb.lora", "");
        records.Refresh();
        Assert.Equal(new LearnedWeights(directory.File("100-bbbb.lora"), 100), records.Learned);
    }

    [Fact]
    public static void ForgottenSentences_DoNotStayInWhatWasLearned()
    {
        using var directory = new TempDirectory();
        // 消すのは設定アプリ。入力している Meltype は、まだ保存していない文を消した後に書き戻さない
        var saves = new LearningSaves(TimeSpan.FromMinutes(1), new FakeTimeProvider());
        directory.Write("sentences.txt", $"まえのぶん\t前の文\t{DateTime.UtcNow.AddDays(-2).Ticks}\n");
        var typing = new SentenceRecords(directory.Path, saves);
        typing.Remember("けすぶん", "消す文");
        saves.FlushAll();
        directory.Write("2-aaaa.lora", "");
        directory.Write("state", "");
        typing.Refresh();
        typing.Remember("けすぶんのつぎ", "消す文の次");

        var settings = new SentenceRecords(directory.Path);
        Assert.Equal(1, settings.CountSince(DateTime.UtcNow.AddHours(-1)));
        Assert.Equal(1, settings.ForgetSince(DateTime.UtcNow.AddHours(-1)));
        Assert.Equal(["sentences.txt"], Directory.GetFiles(directory.Path).Select(Path.GetFileName));
        saves.FlushAll();
        typing.Refresh();
        Assert.Equal(["まえのぶん\t前の文"], Sentences(directory));
        Assert.Equal((1, null), (typing.Count, typing.Learned));

        // 消すものが無ければ、学んだ結果はそのまま
        directory.Write("1-cccc.lora", "");
        Assert.Equal(0, settings.ForgetSince(DateTime.UtcNow.AddHours(-1)));
        typing.Refresh();
        Assert.Equal(1, typing.Learned?.Count);
    }
}
