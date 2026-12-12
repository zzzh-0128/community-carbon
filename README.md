# 社区碳普惠积分系统

居民报名低碳活动、上传凭证、查询积分、兑换并领取社区奖品；工作人员在网页后台审核、管理社区和查看报表。当前交付是本机后端、管理后台和居民端 H5，依据[设计及本地交付调整](docs/superpowers/specs/2026-12-07-community-carbon-design.md)和[实施计划](docs/superpowers/plans/2026-12-07-community-carbon.md)。

## 首次配置

在 Windows 安装 JDK **21**、Node.js **22**（含 npm）和 MySQL **8**。启动脚本不会安装工具、初始化 MySQL 数据目录或安装前端依赖。JDK 路径填写安装根目录，例如 `C:/tools/jdk-21`，MySQL 路径填写包含 `bin/mysql.exe` 的根目录，例如 `C:/tools/mysql-8`；以下路径均为示例。

在 MySQL 中创建专用空演示库 `carbon_local` 和只获该库权限的用户。JDBC 端口须与实际实例一致，常规实例通常为 3306；当前电脑的独立实例为 34068。不要复用重要数据库。后端首次启动通过 Flyway 自动执行 V1–V8，不需手动导入表结构。

在项目根目录打开 PowerShell：

```powershell
New-Item -ItemType Directory -Force .local | Out-Null
Copy-Item docs/local-settings.example.json .local/settings.json
notepad.exe .local/settings.json
```

仅首次复制，已有配置不要覆盖。替换所有占位路径和密码：

```json
{
  "javaHome": "C:/tools/jdk-21",
  "mysqlHome": "C:/tools/mysql-8",
  "databaseUrl": "jdbc:mysql://127.0.0.1:3306/carbon_local",
  "databaseUser": "carbon_local",
  "databasePassword": "<填写本机数据库密码>",
  "adminUsername": "platform_operator",
  "adminPassword": "<填写平台运营员密码>",
  "demoPassword": "",
  "managedMysqlData": null
}
```

`javaHome` 用于后端构建和启动，避免误用系统 Java 8。`mysqlHome` 用于 MySQL 工具或可选托管实例。`managedMysqlData: null` 表示自行启动 MySQL；只有使用已初始化的独立实例时才填写此项，路径指向包含 `host-data` 子目录的工作目录。脚本在 34068 无监听时从该目录启动 MySQL，仅监听回环地址，不会初始化数据目录；该模式的 JDBC URL 也应使用 34068。

平台运营员首次启动时自动创建，已有账号密码不会随配置更改而重置。密码至少 8 个字符、最多 72 个 UTF-8 字节。`demoPassword` 留空时由种子脚本生成并回写，之后保留该值以登录已有演示账号。`.local/` 已忽略，包含密码、登录资料、日志和数据库文件，不得提交或公开分享。

分别安装两个前端的锁定依赖：

```powershell
Push-Location admin
npm.cmd ci
Pop-Location
Push-Location resident
npm.cmd ci
Pop-Location
```

## 启动、演示与停止

在项目根目录运行：

```powershell
.\Start-Local.ps1 -Build
.\Seed-LocalDemo.ps1
```

首次构建 Maven Wrapper 会下载 Maven 和后端依赖，需要可用网络。后续后端源码没有变化时可直接运行 `.\Start-Local.ps1`。

| 服务 | 地址 |
|---|---|
| 管理后台 | http://127.0.0.1:5173 |
| 居民 H5 | http://127.0.0.1:5174 |
| 后端健康检查 | http://127.0.0.1:8080/actuator/health |

私有登录资料见 `.local/登录账号.txt`：平台运营员、青禾演示社区负责人 `demo_owner`、晴川演示社区负责人 `demo_owner_two`、居民 `demo_resident`。两个负责人和居民共用种子脚本保存的演示密码，平台运营员使用配置中的密码。使用独立浏览器会话切换角色。

种子脚本创建青禾的“周末旧物回收”活动、“环保购物袋”奖品及居民的 100 分体验余额。原成员期间重复执行不会重复创建同名示例，也不会重复记入初始积分。它不是重置工具：不会恢复已消费积分、刷新已有活动日期、恢复注销账号或把转走的居民强制转回。转社区和注销请另建虚构居民，保留基础演示账号；长期未用的活动可在后台维护时间。

建议居民报名、上传 PNG/JPEG、申报数量 2.5，再由青禾负责人审核。示例系数 0.56、基础 2 分、每千克 10 分，额度充足时到账 16 分；随后兑换购物袋并由后台审核、确认领取。完整路径见[本地验收记录](release/local-acceptance.md)。[本地隐私与注销说明](docs/local-privacy.md)解释余额放弃、图片删除及保留的去标识账务数据。

```powershell
.\Stop-Local.ps1
.\Start-Local.ps1 -Build
```

停止脚本仅停止本项目记录且 PID、路径和启动时间一致的应用进程，保留 MySQL。后端改动后先停止再加 `-Build` 重建；前端源码由开发服务自动更新，锁文件变更后需停止服务、重新 `npm.cmd ci`。日志见 `.local/logs`，进程记录见 `.local/processes.json`。

## 局域网手机访问

先停止服务，再运行 `.\Start-Local.ps1 -Lan`。手机和电脑连接同一可信 Wi-Fi，用手机浏览器访问 `http://<电脑局域网IPv4>:5174`，可用 `ipconfig` 查看地址。Windows 防火墙按需要允许当前专用网络的 5174（管理后台如需远程访问则为 5173）。`-Lan` 让两个前端监听所有网卡，后端仍在 127.0.0.1:8080，由前端代理 `/api`。手机不要填写 127.0.0.1。

这是局域网 HTTP 开发预览，不提供公网部署或 HTTPS。Chrome 手机尺寸窗口验收不能代替 iPhone Safari、Android 真机、原生权限或安装测试，状态见[后续发布范围](release/deferred-publishing.md)。

## 测试与构建

另建空的 `carbon_test` 库并单独授权，测试用户仅访问该库。集成测试会写入合成账号、社区和业务记录。初始化器要求以下三个变量全部存在，在数据库连接前检查缺失项，但不会判断库名是否安全；务必核对 URL，不要指向 `carbon_local` 或重要数据。

```powershell
$settings = Get-Content -Raw -Encoding UTF8 .local/settings.json | ConvertFrom-Json
$env:JAVA_HOME = $settings.javaHome
$env:CARBON_TEST_DB_URL = 'jdbc:mysql://127.0.0.1:3306/carbon_test'
$env:CARBON_TEST_DB_USER = 'carbon_test'
$env:CARBON_TEST_DB_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host '测试库密码' -AsSecureString)).Password
Push-Location server
.\mvnw.cmd -B -ntp verify
Pop-Location
```

使用项目 `mvnw.cmd`，无需系统 Maven；端口按实际实例修改。仅运行单类可加 `"-Dtest=DeletionIT"` 等选项，集成测试类也由 Surefire 纳入 `verify`。

```powershell
Push-Location admin
npm.cmd test
npm.cmd run build
Pop-Location
Push-Location resident
npm.cmd test
npm.cmd run type-check
npm.cmd run build:h5
npm.cmd run build:app
Pop-Location
```

管理端产物为 `admin/dist`，居民 H5 和 App 资源分别在 `resident/dist/build/h5`、`resident/dist/build/app`。`build:app` 只编译资源，不产生签名 APK、AAB、IPA，也不证明可以安装。

浏览器回归在真实演示服务上创建数据（不是后端隔离测试库）。先启动三服务并运行种子脚本，再在 `resident` 执行 `npm.cmd run test:e2e`。默认使用 `C:/Program Files/Google/Chrome/Application/chrome.exe`，其他路径通过 `CHROME_PATH` 指定；支持 `CARBON_API_ORIGIN`、`RESIDENT_URL`、`ADMIN_URL` 覆盖地址。仅在虚构本地数据上运行。

## 依赖与验收状态

后端锁定 Spring Boot 3.5.7、MyBatis-Plus 3.5.12、Sa-Token 1.42.0，Wrapper 使用 Maven 3.9.11。管理端锁文件解析 Vue 3.5.47、Vite 6.4.6、Element Plus 2.14.9、Axios 1.22.0、ECharts 5.6.0；居民端为 Vue 3.4.21、Vite 5.2.8、uni-app 3.0.0-5030920261208002、TypeScript 5.7.3、Vitest 1.6.1。用 `npm ci` 保持两套工具链各自的兼容版本。

最新可核实的测试、迁移、恢复及浏览器证据集中在[本地验收记录](release/local-acceptance.md)，原生真机和商店工作不计入本地完成项。

## 故障排查

| 现象 | 处理 |
|---|---|
| Java 或 class 版本错误 | 核对 `javaHome/bin/java.exe` 是 JDK 21；手动运行 Wrapper 前设置 `JAVA_HOME`，不要使用系统 Java 8。 |
| 找不到 node/npm 或前端依赖 | 确认 Node 22 在 PATH，分别在两个前端执行 `npm.cmd ci`。 |
| 端口占用或已有启动记录 | 先运行 `Stop-Local.ps1`；用 `Get-NetTCPConnection -State Listen` 查占用来源，不直接结束不明进程。 |
| 后端启动失败/超时 | 查看 `.local/logs/server.err`、`server.log` 及可选的 `mysql.err`，核对 MySQL、JDBC 端口、授权和密码，修正后重试。 |
| 平台密码不符 | 已创建账号不会由配置重置，使用创建时保存的私有资料。 |
| 手机无法访问 | 核对 `-Lan`、同一局域网、电脑 IPv4、防火墙专用网络规则和 5174 端口。 |
| Maven/npm 下载失败 | 检查网络或本机代理再重试；保留锁文件，不随意升级依赖。 |
