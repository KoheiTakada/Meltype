// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
using Meltype.Engine.Conversion;
using Meltype.Engine.Romaji;

namespace Meltype.Engine.Detection;

public enum SpanKind : byte
{
    Japanese,
    English,
    /// <summary>Digits and symbols: they take the style of the text around them.</summary>
    Literal,
    Space,
    /// <summary>Text that must stay exactly as typed (/command, $skill, @file, URLs, :emoji_code:).</summary>
    Verbatim,
}

public enum DetectionMode
{
    /// <summary>Decide per word (the default).</summary>
    Auto,
    /// <summary>Japanese unless a word starts with an upper case letter.</summary>
    JapaneseFirst,
    /// <summary>Every key is Japanese.</summary>
    JapaneseOnly,
}

public sealed class DetectionOptions
{
    public DetectionMode Mode { get; set; } = DetectionMode.Auto;
    /// <summary>"@ の後ろを英語にする": @name stays as typed.</summary>
    public bool AtSignVerbatim { get; set; } = true;
    /// <summary>Treat /command and $skill as verbatim.</summary>
    public bool CommandPrefixVerbatim { get; set; } = true;
    /// <summary>The text right before the composition, which the keys may go on with ("I " then "want").</summary>
    public string TextBefore { get; set; } = "";
    /// <summary>English follows the composition in the text (| is great).</summary>
    public bool BeforeEnglish { get; set; }
    /// <summary>Added to what every typed English word costs, to find the other ways to read the keys: below 0 for more English, above
    /// for less.</summary>
    public int EnglishBias { get; set; }
    /// <summary>The same for every ん typed with one n where the next key could go on with it (tanni: 単に or 単位).</summary>
    public int LoneNBias { get; set; }
}

/// <summary>A word of the typed keys: which of them it has, what it stands for, and what it costs alone.</summary>
public readonly record struct KeyWord(int Start, int End, SpanKind Kind, string Surface, int Cost)
{
    /// <summary>The keys n that are ん alone, though the table reads them together with the next key (nihonno → にほんの).</summary>
    public IReadOnlyList<int> LoneNs { get; init; } = [];
    /// <summary>The reading of a word that has typed letters in it (みとうjr), or null.</summary>
    public string? Reading { get; init; }
    /// <summary>- between two English words (lo-fi): the three are one word.</summary>
    public bool IsHyphen { get; init; }
    /// <summary>w for laughing (sugoiwww).</summary>
    public bool IsLaughter { get; init; }
}

/// <summary>A way to read typed keys: its words in a row, and what they cost together.</summary>
public sealed record KeyReading(IReadOnlyList<KeyWord> Words, int Cost);

/// <summary>Remembered decisions: a word the user switched with 半角/全角 is read the same way next time.</summary>
public interface IDetectionMemory
{
    SpanKind? Lookup(ReadOnlySpan<char> lowerWord);
}

/// <summary>Splits typed keys into English words and Japanese romaji ("kyouhagoogledekensaku" → kyouha | google | dekensaku).
/// Every Japanese word of the dictionary that the keys spell and every English word go into one lattice, and the search of the
/// converter finds the cheapest way through it. An English word costs what its katakana word does and a little more, and has its
/// weights (ゲート and gate both go with 閉じる), so one set of numbers weighs both languages.</summary>
public sealed class LanguageDetector
{
    private readonly KanaKanjiConverter _converter;
    private readonly KeyVocabulary _words;

    public LanguageDetector(LanguageLexicon lexicon, RomajiConverter romaji, KanaKanjiConverter converter, IUserWords? extra = null)
    {
        _converter = converter;
        Romaji = romaji;
        _words = new KeyVocabulary(converter.Dictionary, lexicon, romaji, new KeyConnections(converter.Dictionary, converter.English), extra);
    }

    public RomajiConverter Romaji { get; }

    [ThreadStatic]
    private static KeyLatticeScratch? t_scratch;

    /// <summary>The cheapest way to read the keys, word by word.</summary>
    public KeyReading ReadWords(string raw, DetectionOptions? options = null, IDetectionMemory? memory = null)
    {
        if (raw.Length == 0) return new KeyReading([], 0);
        var scratch = t_scratch ??= new KeyLatticeScratch();
        bool borrowed = !scratch.InUse;
        if (borrowed) scratch.InUse = true;
        try
        {
            var (ways, before) = Ways(raw, options, memory, 1, borrowed ? scratch : null);
            var connections = _words.Connections;
            int hyphenId = connections.IdOf(KeyPos.EnglishHyphen);
            var path = ways[0].Words;
            var words = new List<KeyWord>(path.Count);
            for (int k = 0; k < path.Count; k++)
            {
                var w = (KeyNode)path[k];
                if (w.Begin < before) continue;
                IReadOnlyList<int> loneNs;
                if (w.LoneNs.Count == 0) loneNs = [];
                else
                {
                    var shifted = new int[w.LoneNs.Count];
                    for (int m = 0; m < shifted.Length; m++) shifted[m] = w.LoneNs[m] - before;
                    loneNs = shifted;
                }
                string? reading = null;
                for (int m = 0; m < w.Reading.Length; m++)
                    if (char.IsAsciiLetter(w.Reading[m])) { reading = w.Reading; break; }
                words.Add(new KeyWord(w.Begin - before, w.End - before, w.Kind, w.Surface, w.Cost)
                {
                    LoneNs = loneNs,
                    Reading = reading,
                    IsHyphen = w.Lid == hyphenId,
                    IsLaughter = w.Kind == SpanKind.English && w.Lid == _words.Laugh,
                });
            }
            return new KeyReading(words, ways[0].Cost);
        }
        finally
        {
            if (borrowed) scratch.Release();
        }
    }

    /// <summary>The cheapest ways to read the keys together with the ASCII text right before them (there is no → no; GitHub no →
    /// GitHub の), and how long that is.</summary>
    private (List<KanaKanjiConverter.FoundPath> Ways, int Before) Ways(string raw, DetectionOptions? options, IDetectionMemory? memory, int count, KeyLatticeScratch? scratch = null)
    {
        options ??= new DetectionOptions();
        string text = options.TextBefore;
        int at = options.Mode == DetectionMode.Auto ? LastTyped(text) : text.Length, before = text.Length - at;
        var follows = _converter.After(text[..at]);
        var keys = KeyLattice.Build(_words, text[at..] + raw, before, follows.IsNothing, options, memory, scratch);
        return (_converter.Search(keys, follows, count), before);
    }

    /// <summary>Where the ASCII text at the end of <paramref name="text"/> begins, or the last words of it.</summary>
    private static int LastTyped(string text)
    {
        const int Reach = 40;
        int at = text.Length;
        while (at > 0 && text[at - 1] is >= ' ' and <= '~') at--;
        if (text.Length - at <= Reach) return at;
        int space = text.IndexOf(' ', text.Length - Reach);
        return space < 0 ? text.Length : space + 1;
    }

    /// <summary>The cheapest ways to read the keys: what each costs, and its words with what each stands for and costs alone
    /// (DevTools explain).</summary>
    public IEnumerable<string> Explain(string raw, DetectionOptions? options = null, int count = 1)
    {
        var (ways, before) = Ways(raw, options, null, count);
        var keys = options?.TextBefore[^before..] + raw;
        return ways.Select(way => $"{way.Cost}: {string.Join("  ", way.Words.Cast<KeyNode>().Select(w => $"{keys[w.Begin..w.End]}:{w.Kind.ToString()[0]} {w.Surface} {w.Cost}"))}");
    }
}
