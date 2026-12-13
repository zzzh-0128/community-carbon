param([switch]$Lan, [switch]$Build)
$ErrorActionPreference = 'Stop'
$repo = $PSScriptRoot
$settingsPath = Join-Path $repo '.local/settings.json'
if (!(Test-Path -LiteralPath $settingsPath)) {
    throw '缺少本地配置文件 .local/settings.json，请先补齐数据库和运行环境配置。'
}
$settings = Get-Content -Raw -Encoding UTF8 -LiteralPath $settingsPath | ConvertFrom-Json
$env:JAVA_HOME = $settings.javaHome
$env:MAVEN_USER_HOME = Join-Path $repo '.local/maven-home'
$env:CARBON_DB_URL = $settings.databaseUrl
$env:CARBON_DB_USER = $settings.databaseUser
$env:CARBON_DB_PASSWORD = $settings.databasePassword
$env:CARBON_ADMIN_USERNAME = $settings.adminUsername
$env:CARBON_ADMIN_PASSWORD = $settings.adminPassword
$env:CARBON_API_ORIGIN = 'http://127.0.0.1:8080'
$logs = Join-Path $repo '.local/logs'
New-Item -ItemType Directory -Force -Path $logs | Out-Null
$statePath = Join-Path $repo '.local/processes.json'
if (Test-Path -LiteralPath $statePath) {
    throw '已存在启动记录。请先运行 Stop-Local.ps1，再重新启动。'
}
foreach ($port in 8080,5173,5174) {
    if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) {
        throw "端口 $port 正被占用，请关闭对应的旧开发服务后重试。"
    }
}
$frontendFiles = @(
    'admin/node_modules/vite/bin/vite.js',
    'resident/node_modules/@dcloudio/vite-plugin-uni/bin/uni.js'
)
foreach ($file in $frontendFiles) {
    if (!(Test-Path -LiteralPath (Join-Path $repo $file))) {
        throw '前端依赖尚未就绪，请分别在 admin 和 resident 目录执行 npm ci。'
    }
}
$started = @()

function Start-OwnedProcess($Name, $Executable, $Arguments, $Directory) {
    $process = Start-Process -FilePath $Executable -ArgumentList $Arguments -WorkingDirectory $Directory -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $logs "$Name.log") -RedirectStandardError (Join-Path $logs "$Name.err")
    $script:started += [pscustomobject]@{ name=$Name; id=$process.Id; started=$process.StartTime.ToUniversalTime().ToString('o'); executable=$Executable }
    ConvertTo-Json -InputObject @($script:started) | Set-Content -LiteralPath $statePath -Encoding UTF8
    return $process
}

function Wait-Http($Url, $Process) {
    for ($attempt=0; $attempt -lt 60; $attempt++) {
        if ($Process.HasExited) { throw "服务启动失败，请查看 $logs" }
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 2
            if ($response.StatusCode -eq 200) { return }
        } catch {}
        Start-Sleep -Milliseconds 500
    }
    throw "服务未及时就绪，请查看 $logs"
}

try {
    if ($settings.managedMysqlData) {
        $listener = Get-NetTCPConnection -LocalPort 34068 -State Listen -ErrorAction SilentlyContinue
        if (!$listener) {
            $mysql = Join-Path $settings.mysqlHome 'bin/mysqld.exe'
            Start-Process -FilePath $mysql -ArgumentList '--no-defaults',("--basedir="+$settings.mysqlHome),'--datadir=./host-data','--bind-address=127.0.0.1','--port=34068','--mysqlx=0','--console' -WorkingDirectory $settings.managedMysqlData -WindowStyle Hidden -RedirectStandardError (Join-Path $logs 'mysql.err') | Out-Null
            Start-Sleep -Seconds 3
        }
    }
    $server = Join-Path $repo 'server'
    $jar = Join-Path $server 'target/carbon-server-0.1.0.jar'
    if ($Build -or !(Test-Path -LiteralPath $jar)) {
        Push-Location $server
        try {
            & .\mvnw.cmd -B -ntp ("-Dmaven.repo.local="+(Join-Path $repo '.local/m2')) -DskipTests package
            if ($LASTEXITCODE -ne 0) { throw '后端构建失败。' }
        } finally { Pop-Location }
    }
    $backend = Start-OwnedProcess 'server' (Join-Path $settings.javaHome 'bin/java.exe') '-jar target/carbon-server-0.1.0.jar --server.address=127.0.0.1 --server.port=8080' $server
    Wait-Http 'http://127.0.0.1:8080/actuator/health' $backend
    $node = (Get-Command node.exe -ErrorAction Stop).Source
    $listen = if ($Lan) { '0.0.0.0' } else { '127.0.0.1' }
    $admin = Start-OwnedProcess 'admin' $node ("node_modules/vite/bin/vite.js --host "+$listen+" --port 5173 --strictPort") (Join-Path $repo 'admin')
    Wait-Http 'http://127.0.0.1:5173' $admin
    $resident = Start-OwnedProcess 'resident' $node ("node_modules/@dcloudio/vite-plugin-uni/bin/uni.js -p h5 --host "+$listen+" --port 5174 --strictPort") (Join-Path $repo 'resident')
    Wait-Http 'http://127.0.0.1:5174' $resident
    Write-Output '管理后台 http://127.0.0.1:5173'
    Write-Output '居民端 http://127.0.0.1:5174'
    Write-Output '本地登录资料见 .local/settings.json，运行日志位于 .local/logs。'
    if ($Lan) { Write-Output 'iPhone 与电脑连接同一 Wi-Fi 后，使用电脑局域网 IPv4 地址和 5174 端口打开居民端。' }
} catch {
    & (Join-Path $repo 'Stop-Local.ps1')
    throw
}
