#!/usr/bin/env pwsh
# 画面を開かずに接続先を切り替える CLI のラッパー（Issue #57）。
# 使い方: .\scripts\soundcore-switch-cli.ps1 list
#         .\scripts\soundcore-switch-cli.ps1 switch --target 2
param([Parameter(ValueFromRemainingArguments = $true)][string[]]$CommandArgs)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $root "desktop\build\cli\soundcore-switch-cli.jar"

if (-not (Test-Path $jar)) {
    Write-Error "CLI の jar がありません。先に .\scripts\gradle.ps1 :desktop:cliJar を実行してください: $jar"
    exit 1
}

& java -jar $jar @CommandArgs
exit $LASTEXITCODE
