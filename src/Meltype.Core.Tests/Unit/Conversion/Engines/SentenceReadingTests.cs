// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Text;
using Meltype.Conversion.Engines;
using Meltype.Engine.Conversion;

namespace Meltype.Tests;

/// <summary>変換ボックス全体を聞いた Zenzai の答えから、変換する読みの部分を切り出す。</summary>
public static class SentenceReadingTests
{
    [Theory]
    // 前後の打った文字を目印にする
    [InlineData("せいどはまだmozcのほうがつよい", "せいどはまだ", "精度はまだ|mozc|の方が強い", "精度はまだ")]
    [InlineData("せいどはまだmozcのほうがつよい", "のほうがつよい", "精度はまだ|mozc|の方が強い", "の方が強い")]
    [InlineData("たいかんmozcよりせいどいいぞ", "よりせいどいいぞ", "体感|MOZC|より精度いいぞ", "より精度いいぞ")]
    [InlineData("これはgitのrepoです", "の", "これは|git| |の| |repo|です", "の")]
    // 訳した語も目印になる
    [InlineData("犬をかう", "をかう", "犬|を|飼う", "を飼う")]
    // 目印が答えに残っていない・数字だけ (漢数字になる) では、どこまでが変換する読みか決まらない
    [InlineData("せいどはまだmozcのほうがつよい", "のほうがつよい", "精度はまだもずくの方が強い", null)]
    [InlineData("10にん", "にん", "十人", null)]
    // 1 つのトークンが境目をまたぐと、その確からしさを分けられない
    [InlineData("mozcのほう", "のほう", "mozcの|方", null)]
    public static void PartOf_CutsTheAnswerAtTypedText(string sentence, string reading, string tokens, string? expected) =>
        Assert.Equal(expected, new SentenceReading("", sentence, sentence.IndexOf(reading, StringComparison.Ordinal)).PartOf(Answer(tokens), reading.Length)?.Text);

    [Theory]
    [InlineData("いいぞ？", "良いぞ|?", "良いぞ？")]
    [InlineData("いいぞ?", "良いぞ|?", "良いぞ?")]
    public static void InWidthsOf_WritesSymbolsAsWideAsTheReading(string reading, string tokens, string expected) =>
        Assert.Equal(expected, Answer(tokens).InWidthsOf(reading).Text);

    private static ModelAnswer Answer(string tokens) =>
        new([.. tokens.Split('|').Select(t => Encoding.UTF8.GetBytes(t)).Select(b => new ModelToken(b, -0.1, [(b, -0.1)]))]);
}
