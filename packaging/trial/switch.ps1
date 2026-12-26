# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Meltype Contributors

<#
.SYNOPSIS
試用版 (このフォルダーの Meltype.exe) と、インストールしてある普段の Meltype を入れ替える。
.DESCRIPTION
Meltype キーボードはキーボードフックでキーを受け取るので、2 つを同時に動かすと同じキーを二重に変換する。
試用版を動かしている間だけ普段の Meltype を終了し、試用版がどう終わっても (異常終了でも) 起動し直す。
普段の Meltype の設定・学習データ・自動起動の登録には触らない。
.PARAMETER Back
試用版を終了して、普段の Meltype に戻す。
.PARAMETER Usual
普段の Meltype.exe。
#>
param(
    [switch]$Back,
    [string]$Usual = (Join-Path $env:LOCALAPPDATA 'Programs\Meltype\Meltype.exe')
)

$ErrorActionPreference = 'Stop'
$trial = Join-Path $PSScriptRoot 'Meltype.exe'

function Show-Message([string]$text) {
    Add-Type -AssemblyName System.Windows.Forms
    [void][System.Windows.Forms.MessageBox]::Show($text, 'Meltype 試用版')
}

function Get-Running([string]$path) {
    Get-Process -Name ([IO.Path]::GetFileNameWithoutExtension($path)) -ErrorAction SilentlyContinue | Where-Object { $_.Path -eq $path }
}

# 正規の終了 (Meltype.exe --exit)。変換中の内容と学習データを書いてから終わる。強制終了はしない
function Stop-Meltype([string]$path) {
    $running = @(Get-Running $path)
    if ($running.Count -eq 0) { return $true }
    Start-Process $path '--exit' -Wait
    # 合図の窓を閉じてからプロセスが終わるまで、多重起動の防止がまだ効いている
    foreach ($process in $running) { [void]$process.WaitForExit(10000) }
    return @(Get-Running $path).Count -eq 0
}

function Start-Usual {
    if ((Test-Path $Usual) -and @(Get-Running $Usual).Count -eq 0) { Start-Process $Usual -WorkingDirectory (Split-Path $Usual) }
}

if ($Back) {
    if (Stop-Meltype $trial) { Start-Usual }
    else { Show-Message '試用版を終了できませんでした。タスクトレイの Meltype から終了してください。' }
    return
}

if (@(Get-Running $trial).Count -gt 0) {
    Show-Message '試用版はもう動いています。'
    return
}
$wasRunning = @(Get-Running $Usual).Count -gt 0
if ($wasRunning -and -not (Stop-Meltype $Usual)) {
    Show-Message '普段の Meltype を終了できなかったので、試用版を始めませんでした。'
    return
}
try {
    $started = Get-Date
    $process = Start-Process $trial -WorkingDirectory $PSScriptRoot -PassThru
    $process.WaitForExit()
    # ほかの Meltype が動いていると、Meltype.exe は何も出さずにすぐ終わる
    if (((Get-Date) - $started).TotalSeconds -lt 3) { $failed = '試用版がすぐに終わりました。ほかのフォルダーの Meltype が動いていれば、終了してからもう一度始めてください。' }
}
catch { $failed = "試用版を始められませんでした。`n`n$_" }
finally {
    if ($wasRunning) { Start-Usual }
}
if ($failed) { Show-Message $failed }
