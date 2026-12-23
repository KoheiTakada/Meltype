// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

namespace Meltype.ClipboardHistory;

internal static class ClipboardUrl
{
    public static bool IsNetworkUrl(string value) =>
        // Uri は本文中の空白や改行もエスケープして受理する。コピー全体が URL のときだけ扱う。
        !value.Any(char.IsWhiteSpace) && Uri.TryCreate(value, UriKind.Absolute, out var uri) &&
        (uri.Scheme == Uri.UriSchemeHttps || uri.Scheme == Uri.UriSchemeHttp) && uri.IsWellFormedOriginalString();

    public static string StripParameters(string value)
    {
        int index = value.AsSpan().IndexOfAny('?', '#');
        return index >= 0 && IsNetworkUrl(value.Trim()) ? value[..index] : value;
    }
}
