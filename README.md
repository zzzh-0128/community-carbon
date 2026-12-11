# 社区碳普惠积分系统

居民通过参加低碳活动获得社区积分，社区工作人员在网页后台审核申报、管理积分和奖品。项目按[首版设计](docs/superpowers/specs/2026-12-07-community-carbon-design.md)和[实施计划](docs/superpowers/plans/2026-12-07-community-carbon.md)开发。

## 当前电脑快速启动

当前交付目标为本地运行。项目使用独立的 `carbon_local` 演示库，本机运行配置和平台运营员的登录资料保存在 `.local/settings.json`。该目录已加入 Git 忽略。

在项目根目录打开 PowerShell，运行以下命令启动后端、管理后台和居民端预览。

```powershell
.\Start-Local.ps1
```

管理后台打开 http://127.0.0.1:5173，居民端打开 http://127.0.0.1:5174。后端健康检查位于 http://127.0.0.1:8080/actuator/health。运行日志保存在 `.local/logs`。

首次启动后，在另一个终端运行 `Seed-LocalDemo.ps1` 创建两个本地演示社区、活动、奖品和体验积分。青禾社区负责人为 `demo_owner`，晴川社区负责人为 `demo_owner_two`，居民为 `demo_resident`。完整登录资料见 `.local/登录账号.txt`。同一份演示数据重复初始化时，初始积分按请求编号只记一次。

用 `Stop-Local.ps1` 停止本项目启动的应用进程。源码修改后使用 `Start-Local.ps1 -Build` 重新构建后端。前端开发服务会自动加载源码修改。

iPhone 与电脑连接同一 Wi-Fi 时，用 `Start-Local.ps1 -Lan` 启动，然后在 Safari 中打开电脑的局域网 IPv4 地址和 5174 端口。若 Windows 提示网络访问权限，按实际需要允许当前可信的专用网络访问。

## 在其他环境手动运行管理后台

准备 Java 21、Node.js 22 和 MySQL 8。在 MySQL 中创建空的开发库及专用用户，用户仅获该库的建表和数据读写权限。后端启动时通过 Flyway 依次建表和迁移数据。

在项目根目录打开 PowerShell，将示例库名和用户名替换成自己的开发配置，按提示输入密码。

```powershell
$env:CARBON_DB_URL = 'jdbc:mysql://127.0.0.1:3306/carbon_dev'
$env:CARBON_DB_USER = 'carbon_dev'
$env:CARBON_DB_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host '开发库密码' -AsSecureString)).Password
$env:CARBON_ADMIN_USERNAME = 'platform_operator'
$env:CARBON_ADMIN_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host '新平台运营员密码' -AsSecureString)).Password
Set-Location server
.\mvnw.cmd spring-boot:run
```

首次启动会创建平台运营员；已有运营员的密码会保留。管理员密码至少 8 个字符，最多 72 个 UTF-8 字节。另开一个终端，从项目根目录启动前端。

```powershell
Set-Location admin
npm.cmd ci
npm.cmd run dev
```

打开终端输出的本机网址。社区负责人在登录页注册账号并提交入驻申请。用另一个浏览器会话以平台运营员登录并审核。负责人点击“刷新权限”，即可进入本社区的居民加入审核和角色管理。前端默认将 API 请求转发至本机 8080 端口。

## 运行测试

后端测试会创建合成账号和社区。准备单独命名、单独授权的空测试库，设置 `CARBON_TEST_DB_URL`、`CARBON_TEST_DB_USER` 和 `CARBON_TEST_DB_PASSWORD`。在 `server` 目录运行 `.\mvnw.cmd test`。缺少任一测试配置时，启动会在数据库连接前终止。

在 `admin` 目录运行 `npm.cmd test` 验证角色导航；运行 `npm.cmd run build` 生成生产静态文件至 `admin/dist`。

## 已验证的功能

账号和会话、社区入驻、居民加入审批、规则版本、活动发布和报名、图片凭证申报、审核发放积分、日月额度及积分账本已经过 MySQL 集成测试。管理后台可操作入驻审核、居民审核、活动、规则、申报审核和人工调分。

截至 2026 年 12 月 9 日，22 项后端集成测试通过。Chrome 已连接真实后端验证从社区入驻、居民加入、活动发布和报名，到凭证申报、审核到账 16 分及流水核对的流程。居民端手机 App、奖品兑换和商店发布仍按实施计划推进。
