// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Notation;

namespace Meltype.Conversion;

/// <summary>
/// <see cref="ProperNounCase"/> に渡す文脈。Canonical は小文字の語を固有名詞の一覧の表記にする (一覧に無ければ null。ユーザーが小文字で確定した語も null)。
/// Common は、小文字の綴りが普通の英単語 (固有名詞を足す前の英単語の辞書にある語: apple・zoom) か。
/// Quoted は、区間の並びの中で語より前に打った文字を受け取り、その後ろ (語の位置) が引用符・コードの中か。
/// Preceding・Following は、入力欄のキャレットの前・後ろの確定済みの文字。Quoted・Preceding・Following は確定済みの文字を読むので、使うときだけ呼ぶ。
/// </summary>
internal sealed record ProperNounContext(Func<string, string?> Canonical, Func<string, bool> Common, Func<string, bool>? Quoted = null,
    Func<string?>? Preceding = null, Func<string?>? Following = null);

/// <summary>
/// すべて小文字で打った固有名詞を一覧の表記にする (iphone → iPhone・google → Google)。直すのは英語の区間だけ。
/// 変換しない入力 (打っている間・Enter) でも直すので、変換する前の区間の打った文字を受け取る。変換エンジンには打った文字を渡す (<c>TextComposer.SegmentClauses</c>・<c>EngineClauses.BuildClauses</c>)。
/// 一覧は小文字で引くので、自分で大文字を混ぜて打った語 (IPHONE) は打ったまま。小文字で書きたい語は、ユーザーの propernouns.txt に小文字で書く。
/// 引用符・コードの中の語 (require('jquery')・image = "mysql"・`jquery`) は直さない (<see cref="ProperNounContext.Quoted"/>)。パッケージ・イメージなどの名前を小文字で書く所で、大文字に直すと動かなくなる。
/// ASCII の英数字につながる語 (github.com・src/github・github-actions・googleIME) は、ドメイン・パス・識別子・英文の一部なので直さない (<see cref="Separated"/>)。
/// </summary>
internal static class ProperNounCase
{
    /// <summary>打った文字の区間の並び spans の固有名詞を直した並び (同じ数・順)。</summary>
    public static IReadOnlyList<TextSpan> Apply(IReadOnlyList<TextSpan> spans, ProperNounContext context) =>
        [.. spans.Select((span, i) => RecaseAt(spans, i, context) is { } recased ? span with { Text = recased } : span)];

    /// <summary>ほかの区間とつながらない英語の 1 語 (予測の語・英語の文節の候補)。</summary>
    public static string Word(string word, ProperNounContext context) => RecaseAt([new TextSpan(SpanKind.English, word)], 0, context) ?? word;

    /// <summary>区間 i を直した形。直さないなら null。</summary>
    private static string? RecaseAt(IReadOnlyList<TextSpan> spans, int i, ProperNounContext context)
    {
        if (spans[i].Kind != SpanKind.English || Recase(spans[i].Text, context) is not { } recased) return null;
        if (!Separated(Outward(spans, i, -1, context)) || !Separated(Outward(spans, i, 1, context))) return null;
        return context.Quoted?.Invoke(string.Concat(spans.Take(i).Select(s => s.Text))) == true ? null : recased;
    }

    /// <summary>打った語 raw を一覧の表記にした形 (iphone → iPhone、iphone's → iPhone's)。直さないなら null。</summary>
    internal static string? Recase(string raw, ProperNounContext context)
    {
        if (raw.EndsWith("'s", StringComparison.Ordinal))
            return Recase(raw[..^2], context) is { } stem ? stem + "'s" : null;
        if (context.Canonical(raw) is not { } canonical || canonical == raw) return null;
        // ワークアラウンド: 普通の英単語の綴り (apple・zoom・line) は、英単語として書くことが多いので直さない。ただし表記が小文字と語の途中の大文字を含む語 (TypeScript) は直す。
        // 普通の英単語は途中に大文字を含まないので取り違えない。英単語の辞書から固有名詞として書く語を除く仕組みが無いための代わり
        if (context.Common(raw) && !(canonical.Any(char.IsAsciiLetterLower) && canonical.Skip(1).Any(char.IsAsciiLetterUpper))) return null;
        return canonical;
    }

    /// <summary>
    /// 区間 i の前 (step = -1) か後ろ (step = 1) の文字を、近い順に。隣の区間の打った文字の後に、区間の並びの外の確定済みの文字 (キャレットの前・後ろ) が続く。
    /// Kana は日本語の区間の文字か (英字をかなで見せる)。
    /// </summary>
    private static IEnumerable<(char Char, bool Kana)> Outward(IReadOnlyList<TextSpan> spans, int i, int step, ProperNounContext context)
    {
        for (var j = i + step; j >= 0 && j < spans.Count; j += step)
        {
            foreach (var c in step < 0 ? spans[j].Text.Reverse() : spans[j].Text) yield return (c, spans[j].Kind == SpanKind.Japanese);
        }
        var edge = (step < 0 ? context.Preceding : context.Following)?.Invoke() ?? "";
        foreach (var c in step < 0 ? edge.Reverse() : edge) yield return (c, false);
    }

    /// <summary>
    /// 語の片側の文字 outward (近い順) が、語を区切るか。隣の文字が無い・空白・ASCII 以外なら区切る。
    /// 隣の文字が ASCII の記号なら、その先の文字が ASCII 英数字でないときだけ区切る (文末の github.・(github)・#github。github.com・src/github は区切らない)。
    /// 日本語の区間の英字は、かなで見せるので ASCII 以外として扱う (githubno → GitHubの)。日本語の区間の数字は数字のまま見せるので ASCII (1stkara の 1)。
    /// </summary>
    private static bool Separated(IEnumerable<(char Char, bool Kana)> outward)
    {
        using var chars = outward.GetEnumerator();
        if (!chars.MoveNext() || !IsAscii(chars.Current)) return true;
        if (char.IsAsciiLetterOrDigit(chars.Current.Char)) return false;
        return !chars.MoveNext() || !IsAscii(chars.Current) || !char.IsAsciiLetterOrDigit(chars.Current.Char);
    }

    /// <summary>空白でない ASCII の文字として見せるか (日本語の区間の英字は含めない)。</summary>
    private static bool IsAscii((char Char, bool Kana) c) => !(c.Kana && char.IsAsciiLetter(c.Char)) && char.IsAscii(c.Char) && !char.IsWhiteSpace(c.Char);
}
