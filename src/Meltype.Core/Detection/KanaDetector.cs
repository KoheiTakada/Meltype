// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Libraries.Lexicon;

namespace Meltype.Detection;

/// <summary>辞書 (treat-as-japanese.txt と、ユーザーの japanese.txt) の日本語の語を、かなで引く。</summary>
internal sealed class KanaDetector
{
    private readonly PackedWordSet _words;

    public KanaDetector(IEnumerable<string> canonicalRomajiWords, RomajiDetector romaji)
    {
        var words = new List<string>();
        foreach (var word in canonicalRomajiWords)
        {
            var analysis = romaji.Analyze(word, final: true);
            if (!analysis.IsValid || analysis.Partial.Length > 0) continue;
            words.Add(analysis.Kana);
        }
        _words = PackedWordSet.FromWords(words);
    }

    /// <summary>辞書 (treat-as-japanese.txt) の日本語の語のかなか。</summary>
    public bool IsJapaneseWord(string kana) => _words.Contains(kana);
}
