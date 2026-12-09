# 切り替え速度・成功率のベンチマーク（Issue #56）
#
# `soundcore-switch-cli switch` を決まった回数だけ実行し、次の指標をまとめる。
#
# - 成功率（イヤホンへ要求を出した回数に対して、接続を確認できた割合）
# - 所要時間の中央値・P95（CLI の表示する elapsedMs と、プロセス起動から終了までの合計）
# - 失敗した理由（終了コードと表示文言）
# - `adapter.log` の内訳（一覧・切断・接続・確認・待機・維持）の平均
#
# 使い方（イヤホンを接続し、純正アプリを終了してから実行する）:
#   .\scripts\benchmark-switch.ps1 -Runs 10 -Earbuds "Space A40" -Target 2
#   .\scripts\benchmark-switch.ps1 -Runs 5 -Target "Pixel" -OutFile docs/bench/2026-12-09-empty-slot.json
#
# 注意:
# - 切り替えは実際に接続を変える。測定中は対象の端末を使わない。
# - MAC アドレスなど識別情報はログに出さない（表示名だけを使う）。
param(
    [int]$Runs = 5,

    # イヤホンの指定（名前の一部）。省略時は CLI の既定解決に任せる。
    [string]$Earbuds = "",

    # 接続先の指定（番号・MAC・名前）。必須。
    [Parameter(Mandatory = $true)]
    [string]$Target,

    # CLI の jar。省略時は desktop/build/cli の成果物を使う。
    [string]$CliPath = "",

    # 実行のたびに待つ時間。イヤホンが次のコマンドを受け付けるまで待つ。
    [int]$IntervalSeconds = 5,

    # 結果の JSON を書き出す先。省略時は %TEMP%。
    [string]$OutFile = "",

    # 1回あたりの切り替えの上限（秒）。
    [int]$TimeoutSeconds = 60
)

$ErrorActionPreference = 'Stop'

function Resolve-CliPath {
    if ($CliPath -ne "") {
        if (-not (Test-Path $CliPath)) { throw "CLI が見つかりません: $CliPath" }
        return (Resolve-Path $CliPath).Path
    }
    $repo = Split-Path -Parent $PSScriptRoot
    $candidate = Join-Path $repo "desktop\build\cli\soundcore-switch-cli.jar"
    if (-not (Test-Path $candidate)) {
        throw "CLI が見つかりません: $candidate（先に .\scripts\gradle.ps1 :desktop:cliJar を実行）"
    }
    return $candidate
}

function Get-Percentile {
    param([double[]]$Values, [double]$Percentile)
    if ($Values.Count -eq 0) { return $null }
    $sorted = $Values | Sort-Object
    $index = [Math]::Ceiling($Percentile / 100.0 * $sorted.Count) - 1
    if ($index -lt 0) { $index = 0 }
    return [Math]::Round($sorted[$index], 1)
}

function Get-Median {
    param([double[]]$Values)
    return Get-Percentile -Values $Values -Percentile 50
}

# adapter.log の最後の「切り替え所要」を解析する。
function Read-LastBreakdown {
    param([string]$LogPath)
    if (-not (Test-Path $LogPath)) { return $null }
    $line = Get-Content $LogPath -Tail 200 |
        Where-Object { $_ -match '切り替え所要 合計=(\d+)ms 一覧=(\d+) 切断=(\d+) 接続=(\d+) 確認=(\d+) 待機=(\d+) 維持=(\d+)' } |
        Select-Object -Last 1
    if (-not $line) { return $null }
    $null = $line -match '合計=(\d+)ms 一覧=(\d+) 切断=(\d+) 接続=(\d+) 確認=(\d+) 待機=(\d+) 維持=(\d+)'
    return [ordered]@{
        total    = [int]$Matches[1]
        list     = [int]$Matches[2]
        disconnect = [int]$Matches[3]
        connect  = [int]$Matches[4]
        confirm  = [int]$Matches[5]
        settle   = [int]$Matches[6]
        retention = [int]$Matches[7]
    }
}

$cli = Resolve-CliPath
$logPath = Join-Path $env:APPDATA "SoundcoreSwitch\adapter.log"
$results = @()
$phaseTotals = @{ list = 0; disconnect = 0; connect = 0; confirm = 0; settle = 0; retention = 0 }
$phaseCount = 0

Write-Host "切り替えベンチマーク: $Runs 回 / 対象=$Target"
if ($Earbuds -ne "") { Write-Host "イヤホン指定: $Earbuds" }
Write-Host ""

for ($i = 1; $i -le $Runs; $i++) {
    $arguments = @('-jar', $cli, 'switch', '--target', $Target, '--timeout', "$TimeoutSeconds")
    if ($Earbuds -ne "") { $arguments += @('--earbuds', $Earbuds) }

    $stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    $output = & java @arguments 2>&1 | Out-String
    $stopwatch.Stop()
    $exitCode = $LASTEXITCODE
    $totalMs = $stopwatch.ElapsedMilliseconds

    $switchMs = $null
    if ($output -match '（(\d+)ms）') { $switchMs = [int]$Matches[1] }

    $record = [ordered]@{
        run      = $i
        ok       = ($exitCode -eq 0)
        exitCode = $exitCode
        totalMs  = $totalMs
        switchMs = $switchMs
        output   = ($output.Trim() -split "`r?`n" | Select-Object -First 3) -join " / "
    }
    $results += [pscustomobject]$record

    $breakdown = Read-LastBreakdown -LogPath $logPath
    if ($breakdown -ne $null) {
        foreach ($key in @('list', 'disconnect', 'connect', 'confirm', 'settle', 'retention')) {
            $phaseTotals[$key] += $breakdown[$key]
        }
        $phaseCount++
    }

    $mark = if ($exitCode -eq 0) { "OK " } else { "NG " }
    $switchText = if ($null -eq $switchMs) { "-" } else { "$switchMs ms" }
    Write-Host ("{0}[{1}/{2}] 合計 {3} ms / 切り替え {4} / exit {5}" -f $mark, $i, $Runs, $totalMs, $switchText, $exitCode)

    if ($i -lt $Runs) { Start-Sleep -Seconds $IntervalSeconds }
}

$okCount = @($results | Where-Object { $_.ok }).Count
$successRate = if ($results.Count -eq 0) { 0 } else { [Math]::Round($okCount * 100.0 / $results.Count, 1) }
$switchTimes = @($results | Where-Object { $null -ne $_.switchMs } | ForEach-Object { [double]$_.switchMs })
$totalTimes = @($results | ForEach-Object { [double]$_.totalMs })

$summary = [ordered]@{
    runs        = $results.Count
    successes   = $okCount
    successRate = $successRate
    switchMs    = [ordered]@{
        median = Get-Median -Values $switchTimes
        p95    = Get-Percentile -Values $switchTimes -Percentile 95
        min    = if ($switchTimes.Count -gt 0) { ($switchTimes | Measure-Object -Minimum).Minimum } else { $null }
        max    = if ($switchTimes.Count -gt 0) { ($switchTimes | Measure-Object -Maximum).Maximum } else { $null }
    }
    totalMs     = [ordered]@{
        median = Get-Median -Values $totalTimes
        p95    = Get-Percentile -Values $totalTimes -Percentile 95
    }
    phases      = if ($phaseCount -gt 0) {
        [ordered]@{
            sample = $phaseCount
            list = [Math]::Round($phaseTotals.list / $phaseCount, 0)
            disconnect = [Math]::Round($phaseTotals.disconnect / $phaseCount, 0)
            connect = [Math]::Round($phaseTotals.connect / $phaseCount, 0)
            confirm = [Math]::Round($phaseTotals.confirm / $phaseCount, 0)
            settle = [Math]::Round($phaseTotals.settle / $phaseCount, 0)
            retention = [Math]::Round($phaseTotals.retention / $phaseCount, 0)
        }
    } else { $null }
    conditions  = [ordered]@{
        earbuds = $Earbuds
        target  = $Target
        intervalSeconds = $IntervalSeconds
    }
    results     = $results
}

Write-Host ""
Write-Host "=== まとめ ==="
Write-Host ("成功率: {0}/{1} = {2}%" -f $okCount, $results.Count, $successRate)
$switchMedianText = if ($null -eq $summary.switchMs.median) { "-" } else { "$($summary.switchMs.median) ms" }
$switchP95Text = if ($null -eq $summary.switchMs.p95) { "-" } else { "$($summary.switchMs.p95) ms" }
Write-Host ("切り替え: 中央値 {0} / P95 {1}" -f $switchMedianText, $switchP95Text)
Write-Host ("合計:     中央値 {0} ms / P95 {1} ms" -f $summary.totalMs.median, $summary.totalMs.p95)
if ($summary.phases -ne $null) {
    Write-Host ("内訳平均: 一覧={0} 切断={1} 接続={2} 確認={3} 待機={4} 維持={5} ms" -f `
        $summary.phases.list, $summary.phases.disconnect, $summary.phases.connect, `
        $summary.phases.confirm, $summary.phases.settle, $summary.phases.retention)
}
$failed = @($results | Where-Object { -not $_.ok })
if ($failed.Count -gt 0) {
    Write-Host "失敗:"
    foreach ($item in $failed) { Write-Host ("  #{0} exit {1}: {2}" -f $item.run, $item.exitCode, $item.output) }
}

if ($OutFile -eq "") {
    $stamp = Get-Date -Format "yyyyMMdd-HHmmss"
    $OutFile = Join-Path $env:TEMP "soundcore-benchmark-$stamp.json"
}
$json = $summary | ConvertTo-Json -Depth 6
Set-Content -Path $OutFile -Value $json -Encoding utf8
Write-Host ""
Write-Host "JSON を書き出しました: $OutFile"

