// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Conversion.Engines;

namespace Meltype.Tests;

/// <summary>変換ボックス全体を聞いた Zenzai の答えから、変換する読みの部分を切り出す。</summary>
public static class SentenceReadingTests
{
    [Theory]
    // 前後の打った文字を目印にする
    [InlineData("せいどはまだmozcのほうがつよい", "せいどはまだ", "精度はまだmozcの方が強い", "精度はまだ")]
    [InlineData("せいどはまだmozcのほうがつよい", "のほうがつよい", "精度はまだmozcの方が強い", "の方が強い")]
    [InlineData("たいかんmozcよりせいどいいぞ", "よりせいどいいぞ", "体感MOZCより精度いいぞ", "より精度いいぞ")]
    [InlineData("これはgitのrepoです", "の", "これはgit の repoです", "の")]
    // 訳した語も目印になる
    [InlineData("犬をかう", "をかう", "犬を飼う", "を飼う")]
    // 目印が答えに残っていない・数字だけ (漢数字になる) では、どこまでが変換する読みか決まらない
    [InlineData("せいどはまだmozcのほうがつよい", "のほうがつよい", "精度はまだもずくの方が強い", null)]
    [InlineData("10にん", "にん", "十人", null)]
    public static void PartOf_CutsTheAnswerAtTypedText(string sentence, string reading, string answer, string? expected) =>
        Assert.Equal(expected, new SentenceReading("", sentence, sentence.IndexOf(reading, StringComparison.Ordinal)).PartOf(answer, reading.Length));

    [Theory]
    [InlineData("いいぞ？", "良いぞ?", "良いぞ？")]
    [InlineData("いいぞ?", "良いぞ?", "良いぞ?")]
    public static void InWidthsOf_WritesSymbolsAsWideAsTheReading(string reading, string answer, string expected) =>
        Assert.Equal(expected, EngineConverter.InWidthsOf(reading, answer));
}
