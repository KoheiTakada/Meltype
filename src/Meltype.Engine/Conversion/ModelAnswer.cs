// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
using System.Text;

namespace Meltype.Engine.Conversion;

/// <summary>What a sentence model wrote, token by token.</summary>
public sealed class ModelAnswer(IReadOnlyList<ModelToken> tokens)
{
    public string Text { get; } = Encoding.UTF8.GetString([.. tokens.SelectMany(t => t.Bytes)]);

    /// <summary>What it wrote from the character at <paramref name="start"/> up to the one at <paramref name="end"/>, or null when a token
    /// goes over one of the two.</summary>
    public ModelAnswer? Part(int start, int end)
    {
        int first = Encoding.UTF8.GetByteCount(Text.AsSpan(0, start)), last = first + Encoding.UTF8.GetByteCount(Text.AsSpan(start, end - start)), at = 0;
        var part = new List<ModelToken>();
        foreach (var token in tokens)
        {
            int after = at + token.Bytes.Length;
            if (at < first && after > first || at < last && after > last) return null;
            if (at >= first && after <= last) part.Add(token);
            at = after;
        }
        return new ModelAnswer(part);
    }

    /// <summary>The same answer with those characters of ASCII that <paramref name="reading"/> has in full width (？ but no ?) written as
    /// there: the model is asked, and answers, in half width.</summary>
    public ModelAnswer InWidthsOf(string reading)
    {
        var wide = reading.Where(c => c is >= '！' and <= '～' && !reading.Contains((char)(c - 0xFEE0))).ToHashSet();
        if (wide.Count == 0) return this;
        return new ModelAnswer([.. tokens.Select(t => t with { Bytes = Widen(t.Bytes), Likeliest = [.. t.Likeliest.Select(o => (Widen(o.Bytes), o.LogProbability))] })]);

        // a byte of a character that is not ASCII is never below 0x80
        byte[] Widen(byte[] bytes) => [.. bytes.SelectMany(b => b < 0x80 && wide.Contains((char)(b + 0xFEE0)) ? Encoding.UTF8.GetBytes([(char)(b + 0xFEE0)]) : [b])];
    }

    /// <summary>How much likelier the model found what it wrote from the character at <paramref name="start"/> on than
    /// <paramref name="other"/>: the logarithm of the odds where the two part.</summary>
    public double OddsAgainst(string other, int start)
    {
        var rest = Encoding.UTF8.GetBytes(other).AsSpan();
        int at = 0, from = Encoding.UTF8.GetByteCount(Text.AsSpan(0, start));
        foreach (var token in tokens)
        {
            if (at >= from)
            {
                if (!rest.StartsWith(token.Bytes)) return token.LogProbability - token.LikeliestOf(rest);
                rest = rest[token.Bytes.Length..];
            }
            at += token.Bytes.Length;
        }
        return 0;
    }
}

/// <summary>A token of an answer in UTF-8 (of a rare character only a part), and the likeliest ones in its place, itself among
/// them.</summary>
public sealed record ModelToken(byte[] Bytes, double LogProbability, IReadOnlyList<(byte[] Bytes, double LogProbability)> Likeliest)
{
    /// <summary>How likely the token was that <paramref name="text"/> begins with: at most what the last of the likeliest was, when it
    /// is none of them.</summary>
    internal double LikeliestOf(ReadOnlySpan<byte> text)
    {
        double found = double.NegativeInfinity, last = LogProbability;
        foreach (var (bytes, p) in Likeliest)
        {
            last = Math.Min(last, p);
            if (bytes.Length > 0 && text.StartsWith(bytes)) found = Math.Max(found, p);
        }
        return double.IsNegativeInfinity(found) ? last : found;
    }
}
