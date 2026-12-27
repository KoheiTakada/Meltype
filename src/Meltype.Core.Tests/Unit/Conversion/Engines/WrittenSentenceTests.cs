// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Text;
using Meltype.Detection;
using Meltype.Engine.Conversion;

namespace Meltype.Tests;

/// <summary>Zenzai の答えを、辞書の語とカタカナで読みに当てはめる。</summary>
public static class WrittenSentenceTests
{
    [Theory]
    // 辞書に無いカタカナの語があっても、答えを使う (キチゲ解放 が 基地げ解放 になっていた)
    [InlineData("ぎょむりんがきた", "ギョムリン|が|来た", "ギョムリンが来た")]
    [InlineData("ともだちとぎょむりーぬした", "友達|と|ギョムリーヌ|した", "友達とギョムリーヌした")]
    // 読みと違うカタカナは、Zenzai が作った語なので使わない
    [InlineData("ぎょむりんがきた", "ギョムラン|が|来た", null)]
    [InlineData("ぎょむりんがきた", "ギョムリンゴ|が|来た", null)]
    public static void WordsInKatakana_NeedNotBeListed(string reading, string tokens, string? expected)
    {
        var converter = CompositionDetector.CreateDefault().Engine.Converter;
        var written = converter.Read(Sure(tokens), reading, "", null);
        Assert.Equal(expected, written is null ? null : string.Concat(converter.Convert(reading, null, 1, converter.After(""), written).Select(s => s.Current.Surface)));
    }

    /// <summary>どのトークンも、ほかの続け方よりずっと確かな答え。</summary>
    private static ModelAnswer Sure(string tokens) =>
        new([.. tokens.Split('|').Select(t => Encoding.UTF8.GetBytes(t)).Select(b => new ModelToken(b, -0.1, [(b, -0.1), ([], -12)]))]);
}
