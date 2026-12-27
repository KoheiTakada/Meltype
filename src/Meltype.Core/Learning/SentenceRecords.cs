// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Meltype Contributors

using System.Globalization;
using Meltype.Config;
using Meltype.Libraries.Chars;

namespace Meltype.Learning;

/// <summary>学んだ結果 (Zenzai のモデルに足す差分のファイル)。Count は、記録の先頭から何文を学んだか。</summary>
internal sealed record LearnedWeights(string Path, int Count);

/// <summary>
/// 確定した日本語の文の記録。Meltzenz (<see cref="Conversion.Engines.MeltzenzLearner"/>) が、これで Zenzai に利用者の書き方を学ばせる。
/// 1 行に「読み<Tab>文<Tab>確定した日時 (UTC の Ticks)」で、確定した順に足していく (1 文につき 1 回学ぶので、同じ文も確定するたびに足す)。
/// 学んだ結果からは一部の文だけを忘れさせられないので、記録を消すときは学んだ結果も捨て、残りの記録から学び直させる。
/// </summary>
internal sealed class SentenceRecords
{
    /// <summary>学んだ結果のファイル名は「学んだ文の数-記録の要約.lora」(学ぶプログラムが書く)。</summary>
    private const string LearnedExtension = ".lora";

    private readonly string _folder;
    private readonly string _path;
    private readonly List<string> _pending = [];
    // _pending は、確定するスレッドと保存 (DeferredSaver) のタイマーのスレッドで使う
    private readonly object _gate = new();
    private readonly object _fileGate = new();
    private readonly DeferredSaver _saver;
    private readonly FileStamp _stamp;
    private volatile LearnedWeights? _learned;
    private volatile int _count;

    public SentenceRecords(string folder, LearningSaves? saves = null)
    {
        _saver = new DeferredSaver(Write, saves);
        _folder = folder;
        _path = Path.Combine(folder, "sentences.txt");
        _stamp = new FileStamp(_path);
        _count = Lines().Count();
        _learned = NewestLearned();
    }

    /// <summary>記録と学んだ結果を置くフォルダー。</summary>
    public string Folder => _folder;

    /// <summary>保存した文の数。</summary>
    public int Count => _count;

    /// <summary>今使う、学んだ結果。まだ学んでいない・消したなら null。</summary>
    public LearnedWeights? Learned => _learned;

    /// <summary>
    /// 確定した文を記録する。英字の入った文は、Zenzai に聞くときに英単語を日本語に訳すので読みと文が対にならず、記録しない。
    /// かなのまま確定した文も、かなで書く好みとして記録する。
    /// </summary>
    public void Remember(string reading, string text)
    {
        if (!reading.Any(KanaChars.IsKana) || text.Length == 0 || StaleWords.IsStale(reading, text)) return;
        if ((reading + text).Any(c => char.IsControl(c) || char.IsAsciiLetter(c) || c is >= 'Ａ' and <= 'Ｚ' or >= 'ａ' and <= 'ｚ')) return;
        lock (_gate) _pending.Add(string.Create(CultureInfo.InvariantCulture, $"{reading}\t{text}\t{DateTime.UtcNow.Ticks}"));
        _saver.Request();
    }

    /// <summary>ほかのプロセス (設定アプリ) が記録を書き換えていたら数え直し、学ぶプログラムが書いた・設定アプリが消した結果を見直す。</summary>
    internal void Refresh()
    {
        lock (_fileGate)
        {
            if (_stamp.Changed) Recount();
        }
        _learned = NewestLearned();
    }

    public int CountSince(DateTime sinceUtc) => Lines().Count(line => Used(line) >= sinceUtc.Ticks);

    /// <summary>sinceUtc 以後に確定した文を消す。学んだ結果も捨てる。消した文の数を返す。</summary>
    public int ForgetSince(DateTime sinceUtc)
    {
        try
        {
            lock (_fileGate)
            {
                lock (_gate) _pending.Clear();
                var lines = Lines().ToList();
                var kept = lines.FindAll(line => Used(line) < sinceUtc.Ticks);
                if (kept.Count == lines.Count) return 0;
                // 先に学んだ結果を消す (途中で止まっても、消した文を学んだ結果が残らない)
                foreach (var file in Directory.EnumerateFiles(_folder).Where(file => file != _path).ToList()) File.Delete(file);
                _learned = null;
                DataFile.Write(_path, temp => File.WriteAllLines(temp, kept));
                _stamp.Synced();
                _count = kept.Count;
                return lines.Count - kept.Count;
            }
        }
        catch (Exception ex) when (DataFile.IsFileError(ex))
        {
            Diagnostics.Log.Warn($"確定した文の記録を消せませんでした: {ex.Message}");
            return 0;
        }
    }

    private bool Write()
    {
        try
        {
            lock (_fileGate)
            {
                if (_stamp.Changed)
                {
                    // ほかのプロセスが消した後に、消す前に確定した文を足さない
                    lock (_gate) _pending.Clear();
                    Recount();
                    return true;
                }
                List<string> lines;
                lock (_gate) lines = [.. _pending];
                Directory.CreateDirectory(_folder);
                File.AppendAllLines(_path, lines);
                _stamp.Synced();
                _count += lines.Count;
                lock (_gate) _pending.RemoveRange(0, lines.Count);
            }
            return true;
        }
        catch (Exception ex) when (DataFile.IsFileError(ex))
        {
            Diagnostics.Log.Warn($"確定した文を記録できませんでした: {ex.Message}");
            return false;
        }
    }

    // _fileGate の中で呼ぶ
    private void Recount()
    {
        _stamp.Synced();
        _count = Lines().Count();
    }

    private IEnumerable<string> Lines() => File.Exists(_path) ? File.ReadLines(_path) : [];

    private static long Used(string line) => long.TryParse(line.AsSpan(line.LastIndexOf('\t') + 1), CultureInfo.InvariantCulture, out var used) ? used : 0;

    private LearnedWeights? NewestLearned() => !Directory.Exists(_folder) ? null
        : Directory.EnumerateFiles(_folder, "*" + LearnedExtension)
            .Select(path => new LearnedWeights(path, int.TryParse(Path.GetFileName(path).Split('-')[0], CultureInfo.InvariantCulture, out var count) ? count : 0))
            .MaxBy(learned => learned.Count);
}
