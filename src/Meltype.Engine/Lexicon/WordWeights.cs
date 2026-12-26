// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
using System.Numerics;
using System.Runtime.InteropServices;

namespace Meltype.Engine.Lexicon;

/// <summary>What sentences say about words, in dictionary cost units (500 for a factor of e, negative is more likely): of a word
/// by itself, of two words in a row, and of two words near each other (汗 and かく). Learned by meltype-devtools train.
/// An open addressing table that is read where it lies in the mapped dictionary: one conversion asks for thousands of
/// pairs, and most are not in it.</summary>
public sealed unsafe class WordWeights
{
    // A slot holds 48 bits of the mixed key and the weight; 0 is an empty slot. The bits left out are among those that choose
    // the slot, so practically no key passes for another.
    private const ulong Mix = 0x9E3779B97F4A7C15;
    private readonly ulong* _slots;
    private readonly int _bits;
    private readonly ulong[]? _own;
    private int _free;

    /// <summary>An empty table for up to <paramref name="capacity"/> weights.</summary>
    public WordWeights(int capacity)
    {
        _bits = Math.Max(1, BitOperations.Log2(BitOperations.RoundUpToPowerOf2((uint)Math.Max(1, capacity) * 4 / 3 + 1)));
        _own = GC.AllocateArray<ulong>(1 << _bits, pinned: true);
        _slots = (ulong*)Marshal.UnsafeAddrOfPinnedArrayElement(_own, 0);
        _free = capacity;
    }

    /// <summary>The table that <see cref="Bytes"/> gave, which must stay where it is.</summary>
    internal WordWeights(byte* slots, int length)
    {
        int count = length / sizeof(ulong);
        if (count < 2 || length % sizeof(ulong) != 0 || !BitOperations.IsPow2(count)) throw new InvalidDataException("corrupt weight table");
        _slots = (ulong*)slots;
        _bits = BitOperations.Log2((uint)count);
    }

    internal ReadOnlySpan<byte> Bytes => new(_slots, sizeof(ulong) << _bits);

    /// <summary>The number of a word (FNV-1a), never 0, which stands for no word. The highest bit is not set: those numbers are of
    /// English words (<see cref="EnglishWords.Content"/>).</summary>
    public static uint Id(ReadOnlySpan<char> word, char kind = '\0')
    {
        uint h = 2166136261;
        if (kind != '\0') h = (h ^ kind) * 16777619;
        foreach (char c in word) h = (h ^ c) * 16777619;
        return Math.Max(1, h & int.MaxValue);
    }

    /// <summary>The key of two words near each other, whichever comes first.</summary>
    public static ulong Near(uint a, uint b) => a < b ? Next(a, b) : Next(b, a);

    /// <summary>The key of a word right after another, or of the word by itself after 0.</summary>
    public static ulong Next(uint before, uint word) => (ulong)before << 32 | word;

    /// <summary>In cost units: a word that a cue calls for wins over most of the words that sound the same.</summary>
    public const int Cue = -1500;

    /// <summary>The pairs of a file of cues. A line is a reading, a word, a colon and the words near which the reading is that
    /// word (あつい 暑い : 夏 気温).</summary>
    public static IEnumerable<(uint Word, uint Cue)> ReadCues(string path)
    {
        foreach (var line in File.ReadLines(path))
        {
            if (line.StartsWith('#') || line.Split(" : ") is not [var head, var cues] || head.Split(' ') is not [_, var word]) continue;
            foreach (var cue in cues.ToLowerInvariant().Split(' ', StringSplitOptions.RemoveEmptyEntries))
            {
                yield return (Id(Stem(word)), Id(cue));
                if (Stem(cue).Length < cue.Length) yield return (Id(Stem(word)), Id(Stem(cue)));
            }
        }

        // 暑 for 暑い: the part of a verb or an adjective that the converter knows it by
        static ReadOnlySpan<char> Stem(string word) => word.AsSpan(0, word.AsSpan().LastIndexOfAnyInRange('一', '龯') is >= 0 and var last ? last + 1 : word.Length);
    }

    public int this[ulong key]
    {
        get => (short)_slots[Find(key)];
        set
        {
            if (_own is null) throw new InvalidOperationException("the weights in a dictionary file cannot be changed");
            int i = Find(key);
            if (_slots[i] == 0 && --_free < 0) throw new InvalidOperationException("the weight table is full");
            _slots[i] = key * Mix << 16 | (ushort)(short)Math.Clamp(value, short.MinValue, short.MaxValue);
        }
    }

    // the slot of the key, or the empty one where it belongs
    private int Find(ulong key)
    {
        ulong mixed = key * Mix;
        int mask = (1 << _bits) - 1;
        int i = (int)(mixed >> (64 - _bits));
        while (_slots[i] is var slot && slot != 0 && (slot ^ mixed << 16) >> 16 != 0) i = (i + 1) & mask;
        return i;
    }
}
