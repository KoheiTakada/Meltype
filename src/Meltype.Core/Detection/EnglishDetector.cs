// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Libraries.Lexicon;

namespace Meltype.Detection;

/// <summary>
/// 明らかな英語・技術用語を検出する (設計書 §16)。
/// 語は知っている英単語 (DictionarySource.LoadEnglish) と固有名詞の小文字。
/// ローマ字として成立しない綴り (th, l, v, 子音連続 …) は RomajiDetector 側で英語扱いになる。
/// </summary>
internal sealed class EnglishDetector
{
    internal WordList Words { get; }

    // romanized-japanese.txt の語 (okonomiyaki) を除いた語。打ちかけは日本語を打っている途中 (おこのみや) と区別できない
    private readonly PackedWordSet _completions;

    public EnglishDetector(IEnumerable<string> words)
    {
        Words = new(words);
        _completions = PackedWordSet.FromWords(Words.Words.Where(w => !WordJudge.IsJapaneseOriginWord(w)));
    }

    /// <summary>打ちかけの英単語か (日本語由来の語の頭は数えない)。</summary>
    internal bool IsUnfinishedWord(ReadOnlySpan<char> lower) => _completions.HasPrefix(lower);

    public bool IsPrefix(ReadOnlySpan<char> letters) => letters.Length >= 2 && Words.HasPrefix(letters);

    public void Evaluate(string letters, List<Contribution> output)
    {
        if (letters.Length < 2) return;
        if (Words.ContainsWord(letters))
        {
            output.Add(new Contribution("English", 0, 4, "英語辞書の語と一致"));
        }
        else if (Words.HasPrefix(letters))
        {
            output.Add(new Contribution("English", 0, 3, "英語辞書の語の先頭と一致"));
        }
    }
}
