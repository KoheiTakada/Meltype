// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
namespace Meltype.Engine.Lexicon;

/// <summary>Words in the order of their characters, where they lie in the mapped dictionary.</summary>
internal readonly unsafe struct SortedWords
{
    private readonly int* _starts;
    private readonly char* _characters;
    private readonly int _length;

    /// <param name="starts">Where each word starts, and after them the end of the last.</param>
    public SortedWords(ReadOnlySpan<int> starts, ReadOnlySpan<char> characters)
    {
        if (starts.Length == 0 || starts[0] != 0 || starts[^1] > characters.Length) throw new InvalidDataException("corrupt word index");
        fixed (int* s = starts) _starts = s;
        fixed (char* c = characters) _characters = c;
        (Count, _length) = (starts.Length - 1, characters.Length);
    }

    public int Count { get; }

    public (int First, int End) All => (0, Count);

    public ReadOnlySpan<char> this[int index]
    {
        get
        {
            ArgumentOutOfRangeException.ThrowIfGreaterThanOrEqual((uint)index, (uint)Count, nameof(index));
            return new ReadOnlySpan<char>(_characters, _length)[_starts[index].._starts[index + 1]];
        }
    }

    /// <summary>The place of the word, or -1.</summary>
    public int Find(ReadOnlySpan<char> word) => StartingWith(word) is var (first, end) && first < end && this[first].Length == word.Length ? first : -1;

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
        int first = After(range, shared, next - 1);
        return (first, After((first, range.End), shared, next));
    }

    /// <summary>The first of the range whose next character comes after <paramref name="character"/>.</summary>
    private int After((int First, int End) range, int shared, int character)
    {
        var (low, high) = range;
        while (low < high)
        {
            int middle = (low + high) >>> 1;
            var word = this[middle];
            if (word.Length == shared || word[shared] <= character) low = middle + 1;
            else high = middle;
        }
        return low;
    }
}
