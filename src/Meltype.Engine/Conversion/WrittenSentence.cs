// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
using Meltype.Engine.Lexicon;
using Meltype.Engine.Text;

namespace Meltype.Engine.Conversion;

/// <summary>What a sentence model wrote for a reading, in words of the dictionary.</summary>
internal sealed record WrittenSentence(string Reading, ModelAnswer Answer, List<KanaKanjiConverter.Node> Words);

public sealed partial class KanaKanjiConverter
{
    /// <summary>The costs of the dictionary are 500 for a factor of e. Less and more were worse on held-out sentences.</summary>
    private const int CostOfE = 500;

    /// <summary>How many times the odds of the model count. It reads all of the text before a word, and the costs only words next to and near
    /// each other: with 1 it was turned down in many places where it was right. With 3 and more technical sentences got worse.</summary>
    private const int ModelWeight = 2;

    /// <summary>Finds the words of what a model wrote for the reading after the text, or null when it is not a text of this
    /// reading.</summary>
    internal WrittenSentence? Read(ModelAnswer answer, string reading, string before, IUserWords? user)
    {
        var follows = After(before);
        if (Spell(Build(reading, user, follows), answer.Text, follows) is not { } words) return null;
        words.ForEach(Identify);
        return new WrittenSentence(reading, answer, words);
    }

    /// <summary>Takes over what a model wrote for the reading, or for one that begins like it, where it is surer of it than the lattice
    /// is of its own path. The costs of the lattice are logarithms of probabilities too, so the two are added up: that way the model
    /// tells apart what the dictionary cannot (発酵 and 発行 before 腐敗), and what it makes up is too dear. What the user chose for a
    /// reading stays, and so do the words that Meltype lists: a model hardly knows them.</summary>
    private List<Node> TakeOver(WrittenSentence written, List<Node> path, Lattice lat, TextBefore before)
    {
        int common = lat.Reading.AsSpan().CommonPrefixLength(written.Reading);
        var ours = path;
        var theirs = written.Words.TakeWhile(w => w.End <= common).ToList();
        ours.ForEach(Identify);
        var taken = new List<Node>();
        int i = 0, j = 0, at = 0;
        while (NextPlace(ours, i, theirs, j) is var (a, b))
        {
            var (mine, other) = (ours[i..a], theirs[j..b]);
            var instead = TextOf(other, lat.InDigits);
            bool take = instead != TextOf(mine, lat.InDigits) && !mine.Exists(IsGiven)
                && CostOfE * ModelWeight * written.Answer.OddsAgainst(TextOf(ours[i..], lat.InDigits), at)
                    > Whole([.. taken, .. other, .. ours[a..]]) - Whole([.. taken, .. ours[i..]]);
            taken.AddRange(take ? other.ConvertAll(w => w.From(WordSource.Zenzai)) : mine);
            foreach (var word in other) at += WrittenAt(written.Answer.Text.AsSpan(at), word)!.Length;
            (i, j) = (a, b);
        }
        return [.. taken, .. ours[i..]];

        int Whole(List<Node> words) => CostOf(lat, words, before) + Weigh(words, before);
        static bool IsGiven(Node word) => word.Source == WordSource.UserDictionary || (word.Flags & WordFlags.Meltype) != 0;
    }

    /// <summary>The ends of the words from <paramref name="i"/> and <paramref name="j"/> on up to where a word of either path
    /// ends.</summary>
    internal static (int, int)? NextPlace(List<Node> ours, int i, List<Node> theirs, int j)
    {
        while (i < ours.Count && j < theirs.Count)
        {
            if (ours[i].End == theirs[j].End) return (i + 1, j + 1);
            if (ours[i].End < theirs[j].End) i++;
            else j++;
        }
        return null;
    }

    /// <summary>What the dictionary alone gives the words.</summary>
    internal int CostOf(Lattice lat, List<Node> path, TextBefore before)
    {
        int cost = 0, rid = before.Last.Rid;
        foreach (var word in path)
        {
            cost += Connect(lat, rid, word.Lid) + word.Cost;
            rid = word.Rid;
        }
        return cost + Connect(lat, rid, 0);
    }

    /// <summary>How the text begins with the word, or null if it does not: a model may write a number in digits.</summary>
    private static string? WrittenAt(ReadOnlySpan<char> text, Node word) =>
        text.StartsWith(word.Surface) ? word.Surface : word.InDigits is { } digits && text.StartsWith(digits) ? digits : null;

    /// <summary>What the text has in katakana for the reading from <paramref name="i"/> on and the dictionary does not list: a model knows
    /// slang and names that it does not (キチゲ).</summary>
    private List<Node> InKatakana(Lattice lat, int i, string text, IEnumerable<int> places)
    {
        var words = new List<Node>();
        foreach (int at in places)
        {
            int length = 0;
            while (i + length < lat.Reading.Length && at + length < text.Length && Kana.IsKatakana(text[at + length]) && Kana.ToHiragana(text[at + length]) == lat.Reading[i + length])
            {
                var written = text.Substring(at, ++length);
                if (length > 1 && !lat.BeginAt[i].Exists(w => w.End == i + length && w.Surface == written))
                    words.Add(new Node { Begin = i, End = i + length, Surface = written, Lid = _nounId, Rid = _nounId, Cost = UnknownCost });
            }
        }
        return words;
    }

    /// <summary>The cheapest words, by the dictionary, that spell <paramref name="target"/>, or null.</summary>
    internal List<Node>? Spell(Lattice lat, string target, TextBefore before)
    {
        int n = lat.Reading.Length;
        // the cheapest way to each word and the place in the text at its end; in the order of the reading
        var best = new Dictionary<(Node Word, int At), (int Cost, (Node, int) From)>();
        var start = (Word: before.Last, At: 0);
        var ends = new List<(Node Word, int At)>?[n + 1];
        ends[0] = [start];
        best[start] = (0, start);
        for (int i = 0; i < n; i++)
        {
            foreach (var word in lat.BeginAt[i].Concat(InKatakana(lat, i, target, (ends[i] ?? []).Select(e => e.At).Distinct())))
            {
                foreach (var from in ends[i] ?? [])
                {
                    if (WrittenAt(target.AsSpan(from.At), word) is not { } written) continue;
                    int cost = best[from].Cost + Connect(lat, from.Word.Rid, word.Lid) + word.Cost;
                    var to = (word, from.At + written.Length);
                    if (!best.TryGetValue(to, out var known)) (ends[word.End] ??= []).Add(to);
                    else if (known.Cost <= cost) continue;
                    best[to] = (cost, from);
                }
            }
        }
        var whole = (ends[n] ?? []).Where(e => e.At == target.Length).ToList();
        if (n == 0 || whole.Count == 0) return null;
        var path = new List<Node>();
        for (var at = whole.MinBy(e => best[e].Cost + _dict.Connection(e.Word.Rid, 0)); at != start; at = best[at].From) path.Add(at.Word);
        path.Reverse();
        return path;
    }
}
