$ErrorActionPreference = 'Stop'
$statePath = Join-Path $PSScriptRoot '.local/processes.json'
if (!(Test-Path -LiteralPath $statePath)) { Write-Output '没有本项目的启动记录。'; return }
$records = @(Get-Content -Raw -Encoding UTF8 -LiteralPath $statePath | ConvertFrom-Json)
foreach ($record in $records) {
    $process = Get-Process -Id $record.id -ErrorAction SilentlyContinue
    $expectedStart = ([datetime]$record.started).ToUniversalTime()
    if ($process -and $process.Path -eq $record.executable -and $process.StartTime.ToUniversalTime().Ticks -eq $expectedStart.Ticks) {
        Stop-Process -Id $process.Id -ErrorAction Stop
    }
}
Remove-Item -LiteralPath $statePath
Write-Output '本地应用进程已停止。数据库进程可继续用于开发和测试。'
