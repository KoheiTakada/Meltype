// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Detection;
using Meltype.Engine.Conversion;
using Meltype.Libraries.Chars;

namespace Meltype.Conversion.Engines;

/// <summary>
/// 同梱の辞書 (<see cref="LanguageEngine"/>) で変換し、Zenzai が使えれば、読みに合う Zenzai の答えにする変換エンジン (ユーザー辞書と Meltype の辞書の語はそのまま)。
/// 辞書の変換はその場で終わる。Zenzai は裏で動くので、答えは <see cref="ConversionRequest.Deadline"/> まで待ち、遅れた答えは <see cref="ResultReady"/> で知らせる。
/// </summary>
internal sealed class EngineConverter(LanguageEngine engine, Func<ZenzaiConverter?>? zenzai = null) : IKanjiConverter
{
    /// <summary>1 つの文節に出す候補の数。</summary>
    private const int Candidates = 30;
    private const int CacheCapacity = 256;

    private readonly record struct CacheKey(string Reading, string Before, string? Answer, int UserWordsVersion);
    private readonly object _cacheGate = new();
    private readonly Dictionary<CacheKey, ConversionClause[]> _cache = [];

    private ZenzaiConverter? _subscribed;

    public event Action? ResultReady;

    public IReadOnlyList<ConversionClause>? Convert(ConversionRequest request) => Convert(request, (z, r) => z.Answer(r));

    public IReadOnlyList<ConversionClause>? Cached(ConversionRequest request) => Convert(request, (z, r) => z.CachedAnswer(r));

    /// <summary>漢字かな交じりの文の読み。再変換で使う。</summary>
    public string? Reading(string text) => string.IsNullOrWhiteSpace(text) ? null : engine.Converter.ReadingOf(text);

    private IReadOnlyList<ConversionClause>? Convert(ConversionRequest request, Func<ZenzaiConverter, ConversionRequest, string?> ask)
    {
        var before = request.Before ?? "";
        // 聞かない読みでも、Zenzai は起動しておく (次の文の答えに間に合うように)
        if (request.Zenzai == ZenzaiUse.MozcOnly || zenzai?.Invoke() is not { IsAvailable: true } z || !request.Hiragana.Any(KanaChars.IsKana))
            return Convert(request.Hiragana, before, null);
        Subscribe(z);
        string? answer = null;
        foreach (var question in Questions(request, before))
        {
            if (!z.CanAnswer(question)) continue;
            if (ask(z, question) is not { } whole)
            {
                if (request.Zenzai == ZenzaiUse.Require) return null;
                break;
            }
            answer = question.Sentence is { } sentence ? sentence.PartOf(whole, request.Hiragana.Length) : whole;
            if (answer is not null) break;
        }
        return Convert(request.Hiragana, before, answer is null ? null : InWidthsOf(request.Hiragana, answer));
    }

    /// <summary>答えの記号のうち、読みに全角だけであるもの (？ はあり ? は無い) を全角にする。Zenzai には半角で頼み、答えも半角で返る。</summary>
    internal static string InWidthsOf(string reading, string answer) =>
        string.Concat(answer.Select(c => c is >= '!' and <= '~' && !reading.Contains(c) && (char)(c + 0xFEE0) is var wide && reading.Contains(wide) ? wide : c));

    /// <summary>
    /// Zenzai に聞くこと。まず変換ボックス全体を聞く (せいどはまだmozcのほうがつよい → 精度は…)。長すぎて聞けない・答えから切り出せないときは、この読みだけを聞く。
    /// Zenzai は日本語のモデルなので、英単語は訳した語で伝える (dog + をかう → 犬をかう → 飼う)。
    /// </summary>
    private IEnumerable<ConversionRequest> Questions(ConversionRequest request, string before)
    {
        var (converter, length) = (engine.Converter, request.Hiragana.Length);
        if (request.Sentence is { } s && s.Text.Length > length)
        {
            var ahead = converter.InJapanese(s.Text[..s.Start], inReading: true);
            var sentence = new SentenceReading(converter.InJapanese(s.Before), ahead + request.Hiragana + converter.InJapanese(s.Text[(s.Start + length)..], inReading: true), ahead.Length);
            yield return request with { Hiragana = sentence.Text, Before = sentence.Before, Sentence = sentence };
        }
        yield return request with { Before = converter.InJapanese(before), Sentence = null };
    }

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

    // 持ち主 (ZenzaiHolder) が Zenzai を作り直すので、今の Zenzai にだけつなぐ
    private void Subscribe(ZenzaiConverter z)
    {
        if (ReferenceEquals(z, _subscribed)) return;
        if (_subscribed is not null) _subscribed.ResultReady -= OnZenzaiReady;
        _subscribed = z;
        z.ResultReady += OnZenzaiReady;
    }

    private void OnZenzaiReady() => ResultReady?.Invoke();
}
