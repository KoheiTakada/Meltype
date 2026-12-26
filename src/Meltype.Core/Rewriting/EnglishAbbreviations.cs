// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Collections.Frozen;
using System.Collections.Immutable;
using Meltype.Libraries.Lexicon;

namespace Meltype.Rewriting;

/// <summary>英語の短縮語 (idk) をひらいた形 (I don't know) にする (dictionaries/special/english-abbreviations.txt)。</summary>
internal static class EnglishAbbreviations
{
    private static readonly Lazy<FrozenDictionary<string, ImmutableArray<string>>> Words = new(() =>
        DictionarySource.DataLines(DictionarySource.ReadEmbedded("english-abbreviations.txt"))
            .Select(line => line.Split('\t'))
            .ToFrozenDictionary(fields => fields[0], fields => fields.AsSpan(1).ToImmutableArray(), StringComparer.Ordinal));

    /// <summary>打った語 raw をひらいた形。先頭が大文字なら、ひらいた形の先頭も大文字にする (Pls → Please)。短縮語でなければ空。</summary>
    public static ImmutableArray<string> Expand(string raw) =>
        !Words.Value.TryGetValue(raw.ToLowerInvariant(), out var expanded) ? []
        : char.IsAsciiLetterUpper(raw[0]) ? [.. expanded.Select(e => char.ToUpperInvariant(e[0]) + e[1..])]
        : expanded;

    /// <summary>
    /// 単独で書いた短縮語をひらく案。ひらかない所は固有名詞と同じ (<see cref="ProperNounCase.StandsAlone"/>)。
    /// 途中に大文字のある語 (ASAP) は、その形で書きたくて打っているので、打ったまま。
    /// </summary>
    public static IEnumerable<Rewrite> Propose(IReadOnlyList<RewriteClause> clauses, TypedContext context)
    {
        for (var i = 0; i < clauses.Count; i++)
        {
            if (clauses[i].Kind != RewriteClauseKind.English || clauses[i].Text.Skip(1).Any(char.IsAsciiLetterUpper)) continue;
            if (Expand(clauses[i].Text) is not { Length: > 0 } expanded || !ProperNounCase.StandsAlone(clauses, i, context)) continue;
            yield return new Rewrite(i, 1, expanded, RewriteClauseKind.English);
        }
    }
}
