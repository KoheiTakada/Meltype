// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
using System.Text;
using Meltype.Engine.Lexicon;
using Meltype.Engine.Text;

namespace Meltype.Engine.Conversion;

public sealed partial class KanaKanjiConverter
{
    /// <summary>How much a pair counts, in percent, for the content word right before a word and for those one and two further
    /// back (the best of the values tried on held-out sentences).</summary>
    private static readonly int[] s_near = [100, 60, 40];

    /// <summary>Hypotheses kept at each place of the reading. 32 finds no better sentences.</summary>
    private const int BeamWidth = 16;

    /// <summary>Words that are only on paths this much dearer than the dictionary's best are left out: no weight learned so far
    /// makes up for more.</summary>
    private const int PruneMargin = 6000;

    private struct Hypothesis
    {
        public Node Node;
        public int Prev;
        /// <summary>Of the path so far, and with the cheapest rest by the dictionary alone.</summary>
        public int Cost, Bound;
        /// <summary>The last content words, the nearest first.</summary>
        public uint K1, K2, K3;
    }

    internal readonly record struct FoundPath(List<Node> Words, int Cost, string Surface);

    /// <summary>The words in a row as they are written. Who types a number in kana wants 二十五 rather than 25, which few type like that,
    /// but 25% rather than 二十五%. The digits of two numbers never meet: 三 and 百 are no 3100.</summary>
    private static string TextOf(List<Node> words, bool inDigits, Node? before = null, Node? after = null)
    {
        return string.Concat(words.Select((word, i) => word.InDigits is { } digits
            && (inDigits || After(i) is > '\0' and < '\u0080') && !Meet(Before(i), digits[0]) && !Meet(digits[^1], After(i)) ? digits : word.Surface));

        char Before(int i) => (i > 0 ? words[i - 1] : before) is { Surface: [.., var last] } ? last : '\0';
        char After(int i) => (i + 1 < words.Count ? words[i + 1] : after) is { Surface: [var first, ..] } ? first : '\0';
        static bool Meet(char a, char b) => NumberNotation.IsNumeral(a) && NumberNotation.IsNumeral(b);
    }

    /// <summary>The cheapest paths by the dictionary's costs and the learned weights, one for each text.</summary>
    internal List<FoundPath> Search(Lattice lat, TextBefore before, int results)
    {
        int n = lat.Reading.Length;
        if (Viterbi(lat, 0, n, before.Last.Rid, lat.Follows) is not { } last) return [];
        CostOfRest(lat, last.Total + Connect(lat, last.Rid, lat.Follows) + PruneMargin);

        var beam = new Hypothesis[(n + 1) * BeamWidth];
        var count = new int[n + 1];
        uint Content(int k) => k <= before.Content.Count ? before.Content[^k] : 0;
        beam[0] = new Hypothesis { Node = before.Last, Prev = -1, K1 = Content(1), K2 = Content(2), K3 = Content(3) };
        count[0] = 1;
        int chosen = 0;
        for (int i = 0; i < n; i++)
        {
            // the weights do not argue with what the user chose for a reading, nor with a part of it
            foreach (var node in lat.BeginAt[i])
                if (node.Source == WordSource.UserDictionary) chosen = Math.Max(chosen, node.End);
            int start = i * BeamWidth;
            foreach (var node in lat.BeginAt[i])
            {
                if (node.Rest == int.MaxValue) continue;
                Identify(node);
                bool weigh = node.End > chosen;
                int own = node.Cost + (weigh ? Weight(WordWeights.Next(0, node.Word)) : 0);
                if (weigh && node.Counter != 0) own += Weight(WordWeights.Next(0, node.Counter)) + Weight(WordWeights.Next(node.Word, node.Counter));
                for (int b = start; b < start + count[i]; b++)
                {
                    ref var from = ref beam[b];
                    int cost = from.Cost + Connect(lat, from.Node.Rid, node.Lid) + own;
                    var to = new Hypothesis { Node = node, Prev = b, K1 = from.K1, K2 = from.K2, K3 = from.K3 };
                    if (weigh && from.Node.Last != 0) cost += Weight(WordWeights.Next(from.Node.Last, node.Word));
                    if (weigh && from.Node.IsEnglish && node.Content != 0) cost += Weight(WordWeights.Next(WordNames.EnglishId, node.Word));
                    if (weigh && node.Near != 0)
                        cost += (Near(from.K1, node.Near) * s_near[0] + Near(from.K2, node.Near) * s_near[1] + Near(from.K3, node.Near) * s_near[2]) / 100;
                    if (node.Content != 0) (to.K1, to.K2, to.K3) = (node.Content, from.K1, from.K2);
                    (to.Cost, to.Bound) = (cost, cost + node.Rest);
                    Offer(beam.AsSpan(node.End * BeamWidth, BeamWidth), ref count[node.End], to);
                }
            }
        }

        var found = new List<FoundPath>();
        var seen = new HashSet<string>(StringComparer.Ordinal);
        for (int b = n * BeamWidth; b < n * BeamWidth + count[n] && found.Count < results; b++)
        {
            var path = new List<Node>();
            for (int k = b; beam[k].Prev >= 0; k = beam[k].Prev) path.Add(beam[k].Node);
            path.Reverse();
            var f = new FoundPath(path, beam[b].Bound, TextOf(path, lat.InDigits, before.Last));
            if (seen.Add(f.Surface)) found.Add(f);
        }
        return found;

        int Near(uint content, uint word) => BestNear(content, word).Weight;
    }

    /// <summary>The weight of a word near a content word (0 for none) and its key. For an English word it is that of the meaning that
    /// fits best.</summary>
    private (ulong Key, int Weight) BestNear(uint content, uint word)
    {
        if (content == 0) return default;
        (ulong Key, int Weight) best = (0, int.MaxValue);
        foreach (uint a in _dict.English.Meanings(content))
            foreach (uint b in _dict.English.Meanings(word))
                if (WordWeights.Near(a, b) is var key && Weight(key) is var weight && weight < best.Weight) best = (key, weight);
        return best.Key == 0 ? default : best;
    }

    /// <summary>Gives every word the cheapest way to the end of the reading by the dictionary, or int.MaxValue when it is on no
    /// path up to <paramref name="limit"/>.</summary>
    private void CostOfRest(Lattice lat, int limit)
    {
        // the words are thousands and their parts of speech a few dozen
        var byLid = new Dictionary<int, int>();
        var byRid = new Dictionary<int, int>();
        int n = lat.Reading.Length;
        for (int i = n; i > 0; i--)
        {
            byLid.Clear();
            byRid.Clear();
            if (i < n)
                foreach (var next in lat.BeginAt[i])
                    if (next.Rest != int.MaxValue && (!byLid.TryGetValue(next.Lid, out int old) || next.Rest + next.Cost < old)) byLid[next.Lid] = next.Rest + next.Cost;
            foreach (var node in lat.EndAt[i])
            {
                node.Rest = int.MaxValue;
                if (node.Total == int.MaxValue) continue;
                if (!byRid.TryGetValue(node.Rid, out int rest))
                {
                    rest = i == n ? Connect(lat, node.Rid, lat.Follows) : int.MaxValue;
                    foreach (var (lid, cost) in byLid) rest = Math.Min(rest, cost + Connect(lat, node.Rid, lid));
                    byRid[node.Rid] = rest;
                }
                if (rest != int.MaxValue && node.Total + rest <= limit) node.Rest = rest;
            }
        }
    }

    /// <summary>Keeps the cheapest hypotheses that end at one place in order, and only one of those that no later word can tell
    /// apart.</summary>
    private static void Offer(Span<Hypothesis> beam, ref int count, in Hypothesis h)
    {
        for (int i = 0; i < count; i++)
        {
            ref var o = ref beam[i];
            if (o.Node.Rid != h.Node.Rid || o.Node.Last != h.Node.Last || o.K1 != h.K1 || o.K2 != h.K2 || o.K3 != h.K3) continue;
            if (o.Bound <= h.Bound) return;
            beam[(i + 1)..count].CopyTo(beam[i..]);
            count--;
            break;
        }
        if (count == beam.Length)
        {
            if (beam[count - 1].Bound <= h.Bound) return;
            count--;
        }
        int at = count++;
        for (; at > 0 && beam[at - 1].Bound > h.Bound; at--) beam[at] = beam[at - 1];
        beam[at] = h;
    }

    /// <summary>The weights that count for these words in a row, how much each does, in percent, and whether it is of two words near
    /// each other.</summary>
    internal IEnumerable<(ulong Key, int Percent, bool IsNear)> WeightsOf(IEnumerable<Node> words, TextBefore before)
    {
        var near = before.Content.ToList();
        var last = before.Last;
        foreach (var node in words)
        {
            Identify(node);
            yield return (WordWeights.Next(0, node.Word), 100, false);
            if (last.Last != 0) yield return (WordWeights.Next(last.Last, node.Word), 100, false);
            if (last.IsEnglish && node.Content != 0) yield return (WordWeights.Next(WordNames.EnglishId, node.Word), 100, false);
            if (node.Counter != 0)
            {
                yield return (WordWeights.Next(0, node.Counter), 100, false);
                yield return (WordWeights.Next(node.Word, node.Counter), 100, false);
            }
            last = node;
            for (int k = 0; node.Near != 0 && k < s_near.Length && k < near.Count; k++)
                if (BestNear(near[^(k + 1)], node.Near).Key is var key and not 0) yield return (key, s_near[k], true);
            if (node.Content != 0) near.Add(node.Content);
        }
    }

    internal int Weigh(IEnumerable<Node> words, TextBefore before) => WeightsOf(words, before).Sum(w => Weight(w.Key) * w.Percent) / 100;

    /// <summary>What the weights know a word by: its kind and stem, and for a word that says something about those around it
    /// (not a particle, an auxiliary, a number or a symbol) the stem alone.</summary>
    internal void Identify(Node node)
    {
        if (node.Word != 0) return;
        var fields = _dict.Pos.Fields(node.Lid);
        var kind = _dict.Pos.Kind(node.Lid);
        var stem = WordNames.Stem(node.Surface, fields);
        node.Word = WordWeights.Id(node.OtherReading is { } reading ? WordNames.WithReading(stem, node.Surface, reading) : stem, WordNames.Letter(kind));
        if (kind == PosKind.Number && NumberNotation.AfterNumeral(node.Surface) is { Length: > 0 } counter)
        {
            node.Word = WordWeights.Id(WordNames.Numeral, WordNames.Letter(PosKind.Number));
            node.Counter = WordWeights.Id(counter, WordNames.Letter(PosKind.Suffix));
            node.Content = WordWeights.Id(counter);
            return;
        }
        bool inflects = fields[0] is "動詞" or "形容詞";
        bool alone = kind is PosKind.Particle or PosKind.AuxVerb or PosKind.Symbol or PosKind.BosEos or PosKind.Other or PosKind.Number
            // ている, ない; the さ of 高さ
            || kind == PosKind.Suffix && (inflects || node.Surface.Length == 1 && !WordNames.IsKanji(node.Surface[0]));
        if (!alone) node.Content = WordWeights.Id(stem);
        node.Leans = kind == PosKind.Suffix && inflects;
    }

    /// <summary>The text with Japanese words for the English ones (犬 for dog): what a model that knows only Japanese can go by.
    /// With <paramref name="inReading"/> the text is a reading, and words with hiragana (押す for push) would be read as part of it.</summary>
    internal string InJapanese(string text, bool inReading = false)
    {
        var japanese = new StringBuilder();
        for (int i = 0, length; i < text.Length; i += length)
        {
            for (length = 0; i + length < text.Length && char.IsAsciiLetter(text[i + length]);) length++;
            var word = text.Substring(i, length = Math.Max(1, length));
            japanese.Append(_dict.English.Words.Find(word.ToLowerInvariant()) is >= 0 and var known && _dict.JapaneseFor(known) is { } meaning
                && !(inReading && meaning.Any(c => Kana.IsHiragana(c))) ? meaning : word);
        }
        return japanese.ToString();
    }
}
