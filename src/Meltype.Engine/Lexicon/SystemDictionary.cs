// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors
using System.Buffers.Binary;
using System.IO.MemoryMappedFiles;
using System.Runtime.InteropServices;
using System.Text;

namespace Meltype.Engine.Lexicon;

[StructLayout(LayoutKind.Sequential, Pack = 1)]
internal struct RawEntry
{
    public ushort Lid;
    public ushort Rid;
    public short Cost;
    public byte Flags;
    public byte SurfaceKind; // 0: same as reading, 1: katakana of reading, 2: stored at SurfaceOffset
    public int SurfaceOffset;
}

/// <summary>A word of the system dictionary.</summary>
public readonly record struct DictEntry(string Reading, string Surface, int Lid, int Rid, int Cost, WordFlags Flags);

/// <summary>The compiled dictionary (meltype.dic): words by reading, the connection costs between parts of speech and
/// the bunsetsu boundary rules. Built by <see cref="DictionaryBuilder"/> from the Mozc OSS data, the Mozc-UT
/// dictionaries and the Meltype word dictionaries. The file is mapped into memory (read only, shared by every session):
/// only the pages that conversion touches are loaded, and the system may drop them again under memory pressure.</summary>
public sealed unsafe class SystemDictionary : IDisposable
{
    internal const string Magic = "MLTDIC07";
    internal const int SectionCount = 19;

    private readonly byte* _base;
    private readonly int _length;
    private readonly MemoryMappedFile? _map;
    private readonly MemoryMappedViewAccessor? _view;
    private GCHandle _pinned;
    private int _disposed;
    private readonly int _posCount;
    private readonly int _spellingCount;
    private readonly (int Offset, int Length)[] _sections;
    public PosTable Pos { get; }
    public WordWeights Weights { get; }
    /// <summary>The readings of the words, in hiragana.</summary>
    internal SortedWords Readings { get; }
    internal EnglishWords English { get; }

    private SystemDictionary(byte* data, int length, MemoryMappedFile? map, MemoryMappedViewAccessor? view, GCHandle pinned)
    {
        _base = data;
        _length = length;
        _map = map;
        _view = view;
        _pinned = pinned;
        try
        {
            Validate(out _posCount, out _spellingCount, out _sections, out var pos);
            Pos = pos;
            var weights = _sections[(int)Section.Weights];
            Weights = new WordWeights(_base + weights.Offset, weights.Length);
            Readings = new SortedWords(Ints(Section.ReadingOffsets), Chars(Section.ReadingChars));
            English = new EnglishWords(new SortedWords(Ints(Section.EnglishStarts), Chars(Section.EnglishCharacters)),
                MemoryMarshal.Cast<byte, RawEnglish>(Bytes(Section.English)), MemoryMarshal.Cast<byte, uint>(Bytes(Section.EnglishMeanings)),
                MemoryMarshal.Cast<byte, short>(Bytes(Section.EnglishLetters)));
        }
        catch
        {
            Release();
            throw;
        }
    }

    private ReadOnlySpan<byte> Data => new(_base, _length);

    private void Validate(out int posCount, out int spellingCount, out (int Offset, int Length)[] sections, out PosTable pos)
    {
        var data = Data;
        if (data.Length < 64 || Encoding.ASCII.GetString(data[..8]) != Magic)
            throw new InvalidDataException("not a Meltype dictionary (bad magic)");
        int p = 8;
        posCount = BinaryPrimitives.ReadInt32LittleEndian(data[p..]); p += 4;
        int readingCount = BinaryPrimitives.ReadInt32LittleEndian(data[p..]); p += 4;
        spellingCount = BinaryPrimitives.ReadInt32LittleEndian(data[p..]); p += 4;
        if (data.Length < p + SectionCount * 8) throw new InvalidDataException("corrupt section table");
        sections = new (int, int)[SectionCount];
        for (int i = 0; i < SectionCount; i++)
        {
            int off = BinaryPrimitives.ReadInt32LittleEndian(data[p..]); p += 4;
            int len = BinaryPrimitives.ReadInt32LittleEndian(data[p..]); p += 4;
            // sections of ints, chars and entries must be aligned to their element size
            if (off < 0 || len < 0 || (long)off + len > data.Length || off % 4 != 0) throw new InvalidDataException("corrupt section table");
            sections[i] = (off, len);
        }
        _sectionsForValidation = sections;
        if (posCount <= 0 || readingCount < 0 || spellingCount < 0) throw new InvalidDataException("corrupt header");
        var posOffsets = Ints(Section.PosOffsets);
        var posChars = Chars(Section.PosChars);
        if (posOffsets.Length != posCount + 1) throw new InvalidDataException("corrupt part-of-speech table");
        if (Bytes(Section.Connection).Length < (long)posCount * posCount * 2) throw new InvalidDataException("corrupt connection table");
        if (Bytes(Section.Boundary).Length < ((long)posCount * posCount + 7) / 8) throw new InvalidDataException("corrupt boundary table");
        var features = new List<string>(posCount);
        for (int i = 0; i < posCount; i++)
        {
            int a = posOffsets[i], b = posOffsets[i + 1];
            if (a < 0 || b < a || b > posChars.Length) throw new InvalidDataException("corrupt part-of-speech table");
            features.Add(posChars[a..b].ToString());
        }
        pos = new PosTable(features);
        if (Ints(Section.ReadingOffsets).Length != readingCount + 1 || Ints(Section.EntryStarts).Length != readingCount + 1)
            throw new InvalidDataException("corrupt reading index");
        var es = Ints(Section.EntryStarts);
        if (es[0] != 0 || es[readingCount] > MemoryMarshal.Cast<byte, RawEntry>(Bytes(Section.Entries)).Length)
            throw new InvalidDataException("corrupt reading index");
    }

    private (int Offset, int Length)[]? _sectionsForValidation;

    internal enum Section
    {
        PosOffsets,
        PosChars,
        Connection,
        Boundary,
        ReadingOffsets,
        ReadingChars,
        EntryStarts,
        Entries,
        Surfaces,
        Spellings,
        SpellingChars,
        Info,
        /// <summary>The entries sorted by how they are written (for reconversion).</summary>
        BySurface,
        /// <summary><see cref="WordWeights"/>.</summary>
        Weights,
        /// <summary><see cref="EnglishWords"/>.</summary>
        EnglishStarts,
        EnglishCharacters,
        English,
        EnglishMeanings,
        EnglishLetters,
    }

    /// <summary>Maps the dictionary file (read only; the file may be renamed while mapped, as an update does).</summary>
    public static SystemDictionary Load(string path)
    {
        using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
        long length = fs.Length;
        if (length < 64 || length > int.MaxValue) throw new InvalidDataException("not a Meltype dictionary (size)");
        var map = MemoryMappedFile.CreateFromFile(fs, null, 0, MemoryMappedFileAccess.Read, HandleInheritability.None, leaveOpen: false);
        MemoryMappedViewAccessor? view = null;
        try
        {
            view = map.CreateViewAccessor(0, length, MemoryMappedFileAccess.Read);
            byte* ptr = null;
            view.SafeMemoryMappedViewHandle.AcquirePointer(ref ptr);
            return new SystemDictionary(ptr + view.PointerOffset, (int)length, map, view, default);
        }
        catch
        {
            view?.Dispose();
            map.Dispose();
            throw;
        }
    }

    /// <summary>A dictionary in memory (tests, and tools that build one).</summary>
    public static SystemDictionary Load(byte[] data)
    {
        var pin = GCHandle.Alloc(data, GCHandleType.Pinned);
        return new SystemDictionary((byte*)pin.AddrOfPinnedObject(), data.Length, null, null, pin);
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        Release();
        GC.SuppressFinalize(this);
    }

    // a dictionary that was never disposed: the pinned array must not stay pinned (the mapping is released by its own
    // safe handle when the process ends)
    ~SystemDictionary()
    {
        if (_pinned.IsAllocated) _pinned.Free();
    }

    private void Release()
    {
        if (_view is not null)
        {
            _view.SafeMemoryMappedViewHandle.ReleasePointer();
            _view.Dispose();
        }
        _map?.Dispose();
        if (_pinned.IsAllocated) _pinned.Free();
    }

    private ReadOnlySpan<byte> Bytes(Section s)
    {
        var sec = (_sections ?? _sectionsForValidation!)[(int)s];
        return Data.Slice(sec.Offset, sec.Length);
    }
    private ReadOnlySpan<int> Ints(Section s) => MemoryMarshal.Cast<byte, int>(Bytes(s));
    private ReadOnlySpan<char> Chars(Section s) => MemoryMarshal.Cast<byte, char>(Bytes(s));
    private ReadOnlySpan<RawEntry> Entries => MemoryMarshal.Cast<byte, RawEntry>(Bytes(Section.Entries));

    /// <summary>Cost of putting a word with right id <paramref name="rid"/> before one with left id <paramref name="lid"/>.</summary>
    public int Connection(int rid, int lid)
    {
        var m = MemoryMarshal.Cast<byte, short>(Bytes(Section.Connection));
        return m[rid * _posCount + lid];
    }

    /// <summary>True when a bunsetsu boundary is placed between the two words (segmenter.def).</summary>
    public bool IsBoundary(int rid, int lid)
    {
        long bit = (long)rid * _posCount + lid;
        return (Bytes(Section.Boundary)[(int)(bit >> 3)] & (1 << (int)(bit & 7))) != 0;
    }

    public (int Start, int End) EntryRange(int readingIndex)
    {
        var s = Ints(Section.EntryStarts);
        return (s[readingIndex], s[readingIndex + 1]);
    }

    public int Lid(int e) => Entries[e].Lid;
    public int Rid(int e) => Entries[e].Rid;
    public int Cost(int e) => Entries[e].Cost;
    public WordFlags Flags(int e) => (WordFlags)Entries[e].Flags;

    public string Surface(int e, ReadOnlySpan<char> reading)
    {
        var r = Entries[e];
        return r.SurfaceKind switch
        {
            0 => reading.ToString(),
            1 => Text.Kana.ToKatakana(reading),
            _ => StoredString(r.SurfaceOffset),
        };
    }

    private string StoredString(int offset)
    {
        var chars = Chars(Section.Surfaces);
        int len = chars[offset];
        return chars.Slice(offset + 1, len).ToString();
    }

    public DictEntry Entry(int e, int readingIndex)
    {
        var reading = Readings[readingIndex];
        var r = Entries[e];
        return new DictEntry(reading.ToString(), Surface(e, reading), r.Lid, r.Rid, r.Cost, (WordFlags)r.Flags);
    }

    public IEnumerable<DictEntry> Lookup(string reading)
    {
        int ri = Readings.Find(reading);
        if (ri < 0) yield break;
        var (s, end) = EntryRange(ri);
        for (int e = s; e < end; e++) yield return Entry(e, ri);
    }

    private ReadOnlySpan<char> SpellingAt(int i)
    {
        // table: [spellingOffset, surfaceOffset, flags] per row
        var table = MemoryMarshal.Cast<byte, int>(Bytes(Section.Spellings));
        var chars = Chars(Section.SpellingChars);
        int o = table[i * 3];
        return chars.Slice(o + 1, chars[o]);
    }

    /// <summary>The word as it is written (GitHub) for its place in <see cref="English"/>, or null for small letters.</summary>
    internal string? WrittenEnglish(int index) => English[index].Written is >= 0 and var offset ? StoredString(offset) : null;

    /// <summary>The most usual Japanese word (犬 for dog) for its place in <see cref="English"/>, or null.</summary>
    internal string? JapaneseFor(int index) => English[index].Japanese is >= 0 and var offset ? StoredString(offset) : null;

    /// <summary>Words written with a typed spelling (ray → Ray, github → GitHub).</summary>
    public IReadOnlyList<(string Surface, WordFlags Flags)> LookupSpelling(string spelling)
    {
        var key = spelling.ToLowerInvariant();
        var list = new List<(string, WordFlags)>();
        int lo = 0, hi = _spellingCount;
        while (lo < hi)
        {
            int mid = (lo + hi) >>> 1;
            if (SpellingAt(mid).SequenceCompareTo(key) < 0) lo = mid + 1;
            else hi = mid;
        }
        var table = MemoryMarshal.Cast<byte, int>(Bytes(Section.Spellings));
        for (int i = lo; i < _spellingCount && SpellingAt(i).SequenceEqual(key); i++)
            list.Add((StoredString(table[i * 3 + 1]), (WordFlags)table[i * 3 + 2]));
        return list;
    }

    // ---------------------------------------------------------------- how a written text is read (reconversion)

    /// <summary>Words whose reading is not how the word is read: an alias, a mistake, a symbol.</summary>
    internal const WordFlags NotTheReading = WordFlags.Shortened | WordFlags.Misspelled | WordFlags.Symbol;

    /// <summary>The words written like this, with their readings.</summary>
    internal List<DictEntry> WrittenAs(string surface)
    {
        if (Text.Kana.IsAllHiragana(surface) || Text.Kana.IsAllKatakana(surface))
            return [.. Lookup(Text.Kana.ToHiragana(surface)).Where(e => e.Surface == surface && (e.Flags & NotTheReading) == 0)];
        var index = Ints(Section.BySurface);
        int lo = 0, hi = index.Length;
        while (lo < hi)
        {
            int mid = (lo + hi) >>> 1;
            if (Stored(index[mid]).SequenceCompareTo(surface) < 0) lo = mid + 1;
            else hi = mid;
        }
        var found = new List<DictEntry>();
        for (; lo < index.Length && Stored(index[lo]).SequenceEqual(surface); lo++)
        {
            int reading = Ints(Section.EntryStarts).BinarySearch(index[lo]);
            found.Add(Entry(index[lo], reading >= 0 ? reading : ~reading - 1));
        }
        return found;
    }

    private ReadOnlySpan<char> Stored(int entry)
    {
        var chars = Chars(Section.Surfaces);
        int offset = Entries[entry].SurfaceOffset;
        return chars.Slice(offset + 1, chars[offset]);
    }
}
