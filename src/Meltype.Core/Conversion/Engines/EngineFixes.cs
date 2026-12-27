// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Text;
using Meltype.Libraries.Lexicon;

namespace Meltype.Conversion.Engines;

/// <summary>
/// Mozc がこの語にした文節を、Zenzai の答えで置き換えない語 (<see cref="ConversionClause.UserWord"/>)。
/// <list type="bullet">
/// <item>変換エンジンの補正の語句 (dictionaries/special/ の <see cref="WordDictionary.EngineFixNames"/>) のすべて</item>
/// <item>手で書いた語の辞書 (dictionaries/words/ の *.generated.txt 以外) から mozc.data に入れた語のうち、同じ読みのよく使う語が無いもの (<see cref="AppendWordsWithoutCommonHomophone"/>)</item>
/// </list>
/// mozc.data の語には、どの辞書の語かを表す印が Mozc の候補に付かないので、読みと表記で見分ける。
/// </summary>
internal static class EngineFixes
{
    // 読み → 表記。同じ読みの語が 2 つあることもある
    private static readonly Lazy<PackedKeyTable> Surfaces = new(() =>
    {
        var table = new StringBuilder();
        foreach (var word in WordDictionary.EngineFixNames.SelectMany(name => WordDictionary.ReadEmbedded(name, DictionarySource.Special)))
        {
            foreach (var reading in word.Readings.Where(r => !r.Rare && !r.Shortened && !r.Misspelled)) table.Append(reading.Text).Append('\t').Append(word.Surface).Append('\n');
        }
        AppendWordsWithoutCommonHomophone(table);
        return PackedKeyTable.FromTabText(table.ToString());
    });

    /// <summary>
    /// ワークアラウンド (#3429): Zenzai は語の辞書を知らないので、辞書にしかない語 (人名・新語) を別の語に置き換える (河和シズコ → 川和静子、競プロ → 今日プロ)。
    /// 一方、Zenzai が文脈から選んだ同音異義語の方が正しいこともある (けいせきをひろった: 蛍石 → 形跡)。
    /// どちらが正しいかは Mozc と Zenzai の答えからは決められないので、よく使う語 (readings.generated.txt) と読みが同じ語と、
    /// 読みが 2 文字以下の語 (同音の語が多い) は Zenzai に任せ、残りを守る。
    /// 分野の辞書から機械的に入れた *.generated.txt の語も Zenzai に任せる。数万語あり、語 + 助詞などと読みが重なる語が多い (何時か → 難治化、反対側 → 反体側)。
    /// 語の辞書の語を Zenzai にも渡して選ばせられるようになったら消す。
    /// </summary>
    private static void AppendWordsWithoutCommonHomophone(StringBuilder table)
    {
        var common = PackedWordSet.FromLines(DictionarySource.ReadEmbedded("readings.generated.txt"), firstField: true);
        foreach (var name in WordDictionary.EmbeddedNames.Where(name => !name.EndsWith(".generated.txt", StringComparison.Ordinal)))
            WordDictionary.AppendMozcDataReadings(name, table, reading => reading.Length >= 3 && !common.Contains(reading));
    }

    /// <summary>表を先に作る。語の辞書を読むので 100 ms ほどかかり、最初の変換で作ると入力スレッドが待つ。</summary>
    public static void Load() => _ = Surfaces.Value;

    /// <summary>
    /// 文節 (読み reading・表記 text) が語で始まり、後ろが表記のままのかな (本垢だね の だね) か。
    /// Mozc の文節は語の後ろに助詞・助動詞を付けたものになる。Mozc のユーザー辞書の語の印 (語を含む候補に付く) と同じ範囲にする。
    /// </summary>
    public static bool Contains(string reading, string text)
    {
        var surfaces = Surfaces.Value;
        for (var length = reading.Length; length > 0; length--)
        {
            var rest = reading.AsSpan(length);
            if (!text.AsSpan().EndsWith(rest, StringComparison.Ordinal)) return false;
            if (surfaces.Lookup(reading.AsSpan(0, length)).Contains(text[..^rest.Length])) return true;
        }
        return false;
    }
}
