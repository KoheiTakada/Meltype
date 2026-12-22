// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Diagnostics;
using System.IO.Pipes;
using System.Runtime.Versioning;
using Google.Protobuf;
using Meltype.Conversion.Engines;
using Meltype.DevTools;
using Mozc.Commands;
using Mozc.Ipc;

namespace Meltype.Tests;

// Meltype.Input (名前空間) と同じ名前なので、この名前空間の中で別名にする
using Input = Mozc.Commands.Input;

public static class MozcServerTests
{
    [Fact]
    public static void Start_ReturnsFalseWhenWindowsServerExitsBeforeConnecting()
    {
        if (!OperatingSystem.IsWindows()) return;
        using var directory = new TempDirectory();
        // 引数なしですぐ終了するプログラムで、IPC を開く前に終了する mozc_server を再現する。
        using var mozc = new MozcServer(Path.Combine(Environment.SystemDirectory, "hostname.exe"), directory.Path);
        Assert.False(mozc.Start());
        Assert.True(mozc.IsInstalled);
    }

    [Fact]
    public static async Task Reading_ReturnsNullWhenWindowsServerStopsAnswering()
    {
        if (!OperatingSystem.IsWindows()) return;
        using var directory = new TempDirectory();
        using var stop = new CancellationTokenSource();
        using var mozc = StartFakeWindowsServer(directory, input => input.Type == Input.Types.CommandType.CreateSession ? null : new Output(), stop.Token);
        Assert.True(mozc.Start());
        // 時間切れが働かないと返らないので、テストが止まらないように待つ時間に上限を付ける
        var reading = await Task.Run(() => mozc.Reading("漢字")).WaitAsync(TimeSpan.FromSeconds(20));
        await stop.CancelAsync();
        Assert.Null(reading);
    }

    [Fact]
    public static async Task Reading_ReceivesWindowsAnswerLongerThanReadBuffer()
    {
        if (!OperatingSystem.IsWindows()) return;
        using var directory = new TempDirectory();
        using var stop = new CancellationTokenSource();
        var expected = string.Concat(Enumerable.Repeat("かんじ", 10000));
        using var mozc = StartFakeWindowsServer(directory, input =>
        {
            var output = new Output { Id = 1 };
            if (input.Type != Input.Types.CommandType.SendCommand) return output;
            output.Preedit = new Preedit { Cursor = 0 };
            output.Preedit.Segment.Add(new Preedit.Types.Segment { Annotation = Preedit.Types.Segment.Types.Annotation.None, Key = expected, Value = "漢字", ValueLength = 2 });
            return output;
        }, stop.Token);
        Assert.True(mozc.Start());
        var reading = mozc.Reading("漢字");
        await stop.CancelAsync();
        Assert.Equal(expected, reading);
    }

    /// <summary>answer の答えを返す mozc_server の代わりを動かし、それにつなぐ MozcServer を返す。answer が null を返した要求には答えない。</summary>
    [SupportedOSPlatform("windows")]
    private static MozcServer StartFakeWindowsServer(TempDirectory directory, Func<Input, Output?> answer, CancellationToken stop)
    {
        // 動いていない PID にして、同梱のものと違う mozc_server として扱われないようにする
        var info = new IPCPathInfo { Key = Guid.NewGuid().ToString("N"), ProtocolVersion = 3, ProcessId = int.MaxValue };
        File.WriteAllBytes(directory.File("session.ipc"), info.ToByteArray());
        var pipe = NewPipe();
        _ = Task.Run(async () =>
        {
            while (true)
            {
                using (pipe)
                {
                    await pipe.WaitForConnectionAsync(stop);
                    var request = new byte[65536];
                    var length = await pipe.ReadAsync(request, stop);
                    if (answer(Input.Parser.ParseFrom(request, 0, length)) is not { } output) await Task.Delay(Timeout.Infinite, stop);
                    else
                    {
                        output.ErrorCode = Output.Types.ErrorCode.SessionSuccess;
                        await pipe.WriteAsync(output.ToByteArray(), stop);
                        pipe.WaitForPipeDrain();
                    }
                }
                pipe = NewPipe();
            }
        }, stop);
        return new MozcServer(Path.Combine(Environment.SystemDirectory, "hostname.exe"), directory.Path);

        NamedPipeServerStream NewPipe() =>
            new($"mozc.{info.Key}.session", PipeDirection.InOut, NamedPipeServerStream.MaxAllowedServerInstances, PipeTransmissionMode.Message, PipeOptions.Asynchronous);
    }

    [Theory]
    [InlineData(2u)] // IPC の版が違う
    [InlineData(3u)] // 同梱のものと違う実行ファイル
    public static void Start_DoesNotKillProcessNamedInKeyFile(uint protocolVersion)
    {
        // キーのファイルの PID は、PID の再利用で無関係なプロセスを指すことがある
        if (OperatingSystem.IsWindows()) return;
        using var directory = new TempDirectory();
        var server = directory.Write("mozc_server", "#!/bin/sh\nexit 0\n");
        File.SetUnixFileMode(server, UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute);
        var profile = directory.File("profile");
        Directory.CreateDirectory(profile);
        // 標準入力を開いたままにすると、sh は終了しない
        using var unrelated = Process.Start(new ProcessStartInfo("/bin/sh") { RedirectStandardInput = true })!;
        try
        {
            var info = new IPCPathInfo { Key = Guid.NewGuid().ToString("N"), ProtocolVersion = protocolVersion, ProcessId = (uint)unrelated.Id };
            File.WriteAllBytes(Path.Combine(profile, ".session.ipc"), info.ToByteArray());
            using var mozc = new MozcServer(server, profile);
            Assert.False(mozc.Start());
            Assert.False(unrelated.HasExited);
        }
        finally
        {
            unrelated.Kill();
            unrelated.WaitForExit();
        }
    }
}
