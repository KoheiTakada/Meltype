// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Detection;
using Meltype.Engine.Conversion;
using Meltype.Engines;
using Meltype.Libraries.Chars;

namespace Meltype.Conversion.Engines;

/// <summary>
/// 同梱の辞書 (<see cref="LanguageEngine"/>) で変換し、Zenzai が使えれば、読みに合う Zenzai の答えにする変換エンジン (ユーザー辞書と Meltype の辞書の語はそのまま)。
/// 辞書の変換はその場で終わる。Zenzai が使えるときは裏で推論し、上限 (<see cref="DefaultBudget"/>) を超えたら辞書の答えにする。
/// </summary>
internal sealed class EngineConverter(LanguageEngine engine, Func<ZenzaiConverter?>? zenzai = null, TimeProvider? time = null, TimeSpan? budget = null) : IConversionEngine
{
    /// <summary>1 つの文節に出す候補の数。</summary>
    private const int Candidates = 30;
    private const int CacheCapacity = 256;
    internal static readonly TimeSpan DefaultBudget = TimeSpan.FromMilliseconds(400);

    private readonly TimeProvider _time = time ?? TimeProvider.System;
    private readonly TimeSpan _budget = budget ?? DefaultBudget;
    private readonly record struct CacheKey(string Reading, string Before, string? Answer, int UserWordsVersion);
    private readonly object _cacheGate = new();
    private readonly Dictionary<CacheKey, ConversionClause[]> _cache = [];
    private readonly object _stateGate = new();
    private (int UserWords, ZenzaiConverter? Zenzai, bool CanAnswer) _state;
    private int _generation;
    private ZenzaiConverter? _subscribed;

    public event Action? Changed;

    public int Generation
    {
        get
        {
            var z = Usable();
            var state = (engine.UserWords.Version, z, z?.CanAnswer ?? false);
            lock (_stateGate)
            {
                if (state != _state)
                {
                    _state = state;
                    _generation++;
                }
                return _generation;
            }
        }
    }

    public async Task<IReadOnlyList<ConversionClause>?> ConvertAsync(string hiragana, string? before, CancellationToken cancel)
    {
        var prev = before ?? "";
        var z = Usable();
        if (z is null || !hiragana.Any(KanaChars.IsKana))
            return Convert(hiragana, prev, null);
        Subscribe(z);
        using var late = new CancellationTokenSource(_budget, _time);
        var answer = await z.AnswerAsync(hiragana, engine.Converter.InJapanese(prev), late.Token, cancel).ConfigureAwait(false);
        return Convert(hiragana, prev, answer is null ? null : InWidthsOf(hiragana, answer));
    }

    public Task<IReadOnlyList<ConversionClause>?> LookupAsync(string hiragana, string? before, CancellationToken cancel) =>
        Task.FromResult<IReadOnlyList<ConversionClause>?>(Convert(hiragana, before ?? "", null));

    public bool SetUserDictionary(IReadOnlyList<(string Reading, string Word, string Pos)> words)
    {
        var forms = new UserWordForms(engine.Converter.Dictionary.Pos);
        var registered = words.Select(w => new Meltype.Dictionary.UserWord(w.Reading, w.Word, w.Pos)).ToList();
        engine.UserWords.Replace(forms.Of(registered), UserWordForms.UnwantedOf(registered));
        return true;
    }

    /// <summary>漢字かな交じりの文の読み。再変換で使う。</summary>
    public string? Reading(string text) => string.IsNullOrWhiteSpace(text) ? null : engine.Converter.ReadingOf(text);

    /// <summary>答えの記号のうち、読みに全角だけであるもの (？ はあり ? は無い) を全角にする。Zenzai には半角で頼み、答えも半角で返る。</summary>
    internal static string InWidthsOf(string reading, string answer) =>
        string.Concat(answer.Select(c => c is >= '!' and <= '~' && !reading.Contains(c) && (char)(c + 0xFEE0) is var wide && reading.Contains(wide) ? wide : c));

    private ConversionClause[] Convert(string reading, string before, string? answer)
    {
        var key = new CacheKey(reading, before, answer, engine.UserWords.Version);
        lock (_cacheGate)
            if (_cache.TryGetValue(key, out var cached)) return cached;

        var (converter, words) = (engine.Converter, engine.UserWords.For(reading));
        var written = answer is null ? null : converter.Read(answer, reading, before, words);
        var segments = converter.Convert(reading, words, Candidates, converter.After(before), written: written);
        var agrees = answer is not null && string.Concat(segments.Select(s => s.Current.Surface)) == answer;
        var built = new ConversionClause[segments.Count];
        for (int i = 0; i < segments.Count; i++)
        {
            var s = segments[i];
            built[i] = new ConversionClause(s.Reading, s.Current.Surface, Zenzai: agrees || s.Current.Source == WordSource.Zenzai)
            {
                UserWord = s.Current.Source == WordSource.UserDictionary,
                // 入力中は 1 キーごとに変換し直すが、候補を見るのは変換したときだけ。作るのは変換より何倍も時間がかかる
                Candidates = new ListOnDemand<string>(() => [.. s.Candidates.Select(c => c.Surface)]),
            };
        }
        lock (_cacheGate)
        {
            if (_cache.Count >= CacheCapacity) _cache.Clear();
            _cache[key] = built;
        }
        return built;
    }

    private ZenzaiConverter? Usable() => zenzai?.Invoke() is { IsAvailable: true } z ? z : null;

    // 持ち主 (ZenzaiHolder) が Zenzai を作り直すので、今の Zenzai にだけつなぐ
    private void Subscribe(ZenzaiConverter z)
    {
        if (ReferenceEquals(z, _subscribed)) return;
        if (_subscribed is not null) _subscribed.Started -= OnZenzaiStarted;
        _subscribed = z;
        z.Started += OnZenzaiStarted;
    }

    private void OnZenzaiStarted() => Changed?.Invoke();

    /// <summary>初めて読むときに作る一覧。</summary>
    private sealed class ListOnDemand<T>(Func<IReadOnlyList<T>> make) : IReadOnlyList<T>
    {
        private readonly Lazy<IReadOnlyList<T>> _items = new(make);

        public int Count => _items.Value.Count;

        public T this[int index] => _items.Value[index];

        public IEnumerator<T> GetEnumerator() => _items.Value.GetEnumerator();

        System.Collections.IEnumerator System.Collections.IEnumerable.GetEnumerator() => GetEnumerator();
    }
}
