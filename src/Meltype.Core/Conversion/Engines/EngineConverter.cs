// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using Meltype.Detection;
using Meltype.Engine.Conversion;
using Meltype.Libraries.Chars;

namespace Meltype.Conversion.Engines;

/// <summary>
/// 同梱の辞書 (<see cref="LanguageEngine"/>) で変換し、Zenzai が使えれば、Zenzai のほうが確かな語だけ Zenzai の書いた文字にする変換エンジン。
/// 辞書の変換はその場で終わる。Zenzai は裏で動くので、答えは <see cref="ConversionRequest.Deadline"/> まで待ち、遅れた答えは <see cref="ResultReady"/> で知らせる。
/// </summary>
internal sealed class EngineConverter(LanguageEngine engine, Func<ZenzaiConverter?>? zenzai = null) : IKanjiConverter
{
    /// <summary>1 つの文節に出す候補の数。</summary>
    private const int Candidates = 30;

    private ZenzaiConverter? _subscribed;

    public event Action? ResultReady;

    public IReadOnlyList<ConversionClause>? Convert(ConversionRequest request) => Convert(request, (z, r) => z.Answer(r));

    public IReadOnlyList<ConversionClause>? Cached(ConversionRequest request) => Convert(request, (z, r) => z.CachedAnswer(r));

    /// <summary>漢字かな交じりの文の読み。再変換で使う。</summary>
    public string? Reading(string text) => string.IsNullOrWhiteSpace(text) ? null : engine.Converter.ReadingOf(text);

    private List<ConversionClause>? Convert(ConversionRequest request, Func<ZenzaiConverter, ConversionRequest, ModelAnswer?> ask)
    {
        var before = request.Before ?? "";
        // 聞かない読みでも、Zenzai は起動しておく (次の文の答えに間に合うように)
        if (request.Zenzai == ZenzaiUse.MozcOnly || zenzai?.Invoke() is not { IsAvailable: true } z || !IsWorthAsking(request, before))
            return Convert(request.Hiragana, before, null);
        Subscribe(z);
        ModelAnswer? answer = null;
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
        return Convert(request.Hiragana, before, answer?.InWidthsOf(request.Hiragana));
    }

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

    /// <summary>Zenzai に聞く値打ちがあるか。前の文字も無い 1 語だけの読みは、選ぶ手がかりが無く、辞書のほうが当たる。</summary>
    private bool IsWorthAsking(ConversionRequest request, string before) => request.Hiragana is var reading && reading.Any(KanaChars.IsKana)
        && (before.Length > 0 || request.Sentence?.Text.Length > reading.Length || engine.Converter.Dictionary.Readings.Find(reading) < 0 && !engine.UserWords.For(reading).ExtraWords(reading).Any());

    private List<ConversionClause> Convert(string reading, string before, ModelAnswer? answer)
    {
        var (converter, words) = (engine.Converter, engine.UserWords.For(reading));
        var written = answer is null ? null : converter.Read(answer, reading, before, words);
        var segments = converter.Convert(reading, words, Candidates, converter.After(before), written: written);
        var agrees = answer is not null && string.Concat(segments.Select(s => s.Current.Surface)) == answer.Text;
        return segments.ConvertAll(s => new ConversionClause(s.Reading, s.Current.Surface, Zenzai: agrees || s.Current.Source == WordSource.Zenzai)
        {
            UserWord = s.Current.Source == WordSource.UserDictionary,
            // 入力中は 1 キーごとに変換し直すが、候補を見るのは変換したときだけ。作るのは変換より何倍も時間がかかる
            Candidates = new ListOnDemand<string>(() => [.. s.Candidates.Select(c => c.Surface)]),
        });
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
