// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Text.Json.Serialization;
using Meltype.Engine.Conversion;

namespace Meltype.Conversion.Engines;

/// <summary>llama-server の /completion の答え。</summary>
internal sealed record ZenzaiReply(
    [property: JsonPropertyName("content")] string? Content,
    [property: JsonPropertyName("completion_probabilities")] IReadOnlyList<ZenzaiReply.Token>? Tokens)
{
    /// <summary>語 (トークン)。Bytes は UTF-8 の 1 バイトずつの数 (珍しい字は 1 文字が 2 つ以上の語に分かれる)、Likeliest はその位置で確からしかった語。</summary>
    internal sealed record Token(
        [property: JsonPropertyName("bytes")] IReadOnlyList<int> Bytes,
        [property: JsonPropertyName("logprob")] double LogProbability,
        [property: JsonPropertyName("top_logprobs")] IReadOnlyList<Token>? Likeliest)
    {
        [JsonIgnore]
        public byte[] Utf8 => [.. Bytes.Select(b => (byte)b)];
    }

    /// <summary>書いた文字と確からしさ (n_probs を付けて頼んだとき)。1 語も書かなければ null。</summary>
    public ModelAnswer? Read() => Tokens is not { Count: > 0 } tokens ? null
        : new ModelAnswer([.. tokens.Select(t => new ModelToken(t.Utf8, t.LogProbability, [.. (t.Likeliest ?? []).Select(o => (o.Utf8, o.LogProbability))]))]);
}

[JsonSourceGenerationOptions]
[JsonSerializable(typeof(ZenzaiReply))]
internal sealed partial class ZenzaiJsonContext : JsonSerializerContext;
