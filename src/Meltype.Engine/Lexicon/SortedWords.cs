// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
using System.Runtime.InteropServices;

namespace Meltype.Engine.Lexicon;

/// <summary>Words in the order of their characters, where they lie in the mapped dictionary. A character is one byte, its place in the
/// alphabet of the words.</summary>
internal readonly unsafe struct SortedWords
{
    private readonly FrontCoded _words;
    private readonly char* _alphabet;
    private readonly int _letters;

    /// <param name="alphabet">Every character of the words in ascending order.</param>
    public SortedWords(ReadOnlySpan<int> blocks, ReadOnlySpan<char> alphabet, ReadOnlySpan<byte> bytes)
    {
        if (alphabet.Length > byte.MaxValue + 1) throw new InvalidDataException("corrupt alphabet");
        _words = new FrontCoded(blocks, bytes);
        fixed (char* a = alphabet) _alphabet = a;
        _letters = alphabet.Length;
    }

    public int Count => _words.Count;

    public (int First, int End) All => (0, Count);

    public int Length(int index) => _words.Length(index);

    public string this[int index]
    {
        get
        {
            Span<byte> word = stackalloc byte[FrontCoded.Longest];
            Span<char> text = stackalloc char[FrontCoded.Longest];
            int length = _words.Read(index, word);
            var alphabet = new ReadOnlySpan<char>(_alphabet, _letters);
            for (int i = 0; i < length; i++) text[i] = alphabet[word[i]];
            return text[..length].ToString();
        }
    }

    /// <summary>The place of the word, or -1.</summary>
    public int Find(ReadOnlySpan<char> word) => StartingWith(word) is var (first, end) && first < end && Length(first) == word.Length ? first : -1;

    /// <summary>The words that begin with <paramref name="start"/>; the first of them may be it.</summary>
    public (int First, int End) StartingWith(ReadOnlySpan<char> start)
    {
        var range = All;
        for (int i = 0; i < start.Length && range.First < range.End; i++) range = GoingOnWith(range, i, start[i]);
        return range;
    }

    /// <summary>Those of <paramref name="range"/>, words that share their first <paramref name="shared"/> characters, that go on
    /// with <paramref name="next"/>.</summary>
    public (int First, int End) GoingOnWith((int First, int End) range, int shared, char next)
    {
        int letter = new ReadOnlySpan<char>(_alphabet, _letters).BinarySearch(next);
        if (letter < 0) return (range.First, range.First);
        int first = _words.After(range, shared, letter - 1);
        return (first, _words.After((first, range.End), shared, letter));
    }

    /// <param name="words">Distinct words in ordinal order.</param>
    public static (byte[] Blocks, byte[] Alphabet, byte[] Bytes) Pack(IReadOnlyList<string> words)
    {
        char[] alphabet = [.. words.SelectMany(w => w).Distinct().Order()];
        if (alphabet.Length > byte.MaxValue + 1) throw new InvalidDataException($"{alphabet.Length} different characters in the words, more than a byte can tell apart");
        var (blocks, bytes) = FrontCoded.Pack(words.Select(w => w.Select(c => (byte)alphabet.AsSpan().BinarySearch(c)).ToArray()));
        return (blocks, [.. MemoryMarshal.AsBytes(alphabet.AsSpan())], bytes);
    }
}
