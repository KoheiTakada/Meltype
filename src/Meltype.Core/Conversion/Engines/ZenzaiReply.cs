// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Text.Json.Serialization;

namespace Meltype.Conversion.Engines;

/// <summary>llama-server の /completion の答え。</summary>
internal sealed record ZenzaiReply([property: JsonPropertyName("content")] string? Content);

[JsonSourceGenerationOptions]
[JsonSerializable(typeof(ZenzaiReply))]
internal sealed partial class ZenzaiJsonContext : JsonSerializerContext;
