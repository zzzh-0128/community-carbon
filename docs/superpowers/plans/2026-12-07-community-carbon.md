# 社区碳普惠积分系统实施计划

> 执行者按任务勾选。逐项独立开发和复核使用 superpowers:subagent-driven-development，同一会话连续实施使用 superpowers:executing-plans。

**交付目标**　居民用 iPhone 或 Android 手机完成低碳活动报名、凭证上传、积分入账和奖品领取。社区独立运营，支持转社区，两个移动平台均有可复现的签名发布流程。

**架构与技术栈**　Spring Boot、MyBatis-Plus、MySQL 和 Sa-Token 组成单体后端。uni-app + Vue 3 居民端和 Vue 3 + Element Plus、Axios、ECharts 后台共用 HTTPS API。Maven、Vite、Git 用于构建和版本管理，Nginx 提供 HTTPS 入口。

**设计依据**　[已确认的首版设计稿](../specs/2026-12-07-community-carbon-design.md)

## 全局约束

- 登录身份决定可访问的社区及角色。居民同时最多有一个有效归属，历史账本只读，转入新账本从零开始。
- 所有积分用整数记账，减排量和换算系数用十进制定点数。以北京时间的行为发生日期归集日、月额度。
- 申请转入和审批通过前都查未审申报与未完结订单。转入前旧归属持续有效。
- 真实 MySQL 验证事务、锁、唯一约束与迁移。测试库单独命名和授权。生产密钥、签名材料和真实用户凭证留在发布环境。
- 当前交付验收本机后端、管理后台和居民端 H5；保留 uni-app 跨平台配置。签名安装与商店发布后续安排。

## 工程目录与执行约定

| 目录 | 职责 |
|---|---|
| `server/` | Maven Wrapper、后端、增量数据库迁移和真实数据库集成测试 |
| `admin/` | 平台运营及社区管理网页，按角色显示业务入口 |
| `resident/` | uni-app 手机端，页面、会话、图片上传及请求重试 |
| `deploy/`、`release/` | Nginx、服务配置示例、构建说明、真机和商店发布记录 |

下文 Java 文件相对 `server/src/main/java/cn/community/carbon/`，测试类相对 `server/src/test/java/cn/community/carbon/`，迁移脚本放在 `server/src/main/resources/db/migration/`。拟采用 JDK 21 和 Maven Wrapper；首次搭建时验证 Spring Boot、MyBatis-Plus 和 Sa-Token 的兼容组合后锁定版本。前端提交依赖锁文件。当前目录尚无 Git 仓库，实施时初始化本地版本管理。

每项按三个复核点推进：先写表中指定测试，运行并记录预期失败；再实现接口及界面；最后重跑测试，通过后单独提交。后端在 `server/` 运行 `.\mvnw.cmd "-Dtest=测试类名" test`。前端在对应项目运行 `npm run test:unit`，后台另运行 `npm run build`，居民端运行 `npm run build:app` 检查 App 资源编译，签名安装包在任务 10 验证。

## 优先复核的五个边界

| 情形 | 预期与归属任务 |
|---|---|
| 审核期间积分规则变化，或行为发生在北京时间月底 | 按提交时的规则版本和行为所属月份计算，任务 4 |
| 弱网重试下单，或两人争最后一件奖品 | 同请求返回同订单，库存最多成功扣一次，任务 5 |
| 转入审批和原社区兑换同时发生 | 两者按归属锁串行，只有符合前置条件的操作可提交，任务 7 |
| 跨社区猜测资源编号、图片或导出地址 | 服务端拒绝访问，任务 3、8 |
| 注销与发放并发，或图片物理清理失败 | 订单只进入一个终态，图片访问立即失效，物理清理可重试，任务 9 |

## 任务与验收

### 1. 启动服务并建立真实登录会话

- [x] 在 `auth/SessionIT.java` 写注册、重复账号、密码错误、登录、退出后调用受保护接口的测试。预期分别为 201、409、401、200、401。建立最小 Maven 测试工程并运行该测试，确认缺少业务实现时失败。
- [x] 创建 `server/pom.xml`、Wrapper、`CarbonApplication.java`、`auth/SessionController.java`、`V1__identity.sql`。采用用户名和密码，密码单向散列。提供 `POST /api/accounts`、`POST /api/sessions`、`DELETE /api/sessions/current`、`GET/PATCH /api/me`。管理员初始授权通过部署方注入，普通注册只授予居民身份。
- [x] 在独立 MySQL 测试库运行 SessionIT，并验证空库迁移、已有库重启和健康检查。确保日志无明文密码或令牌。

### 2. 建立两个独立运营的社区

- [x] 在 `community/CommunityIT.java` 验证入驻驳回可重提、通过后负责人取得本社区权限；两份并发加入申请至多一份待审；目标社区审批成功后取得有效归属和零余额账本。
- [x] 创建 `community/CommunityApplicationService.java`、`membership/MembershipService.java`、`V2__community_membership.sql`。实现社区目录、入驻申请及平台审核、加入申请及社区审核/驳回/居民撤回。提供 `GET /api/me/membership` 返回当前社区、成员关系编号和待审申请。每居民固定一条归属锁记录，即使尚未入驻也可锁定。
- [x] 在 `admin/src/views/CommunityApplications.vue`、`MemberApplications.vue` 接入真实审批接口，提供社区负责人提交入口及本社区管理员角色维护。以两个社区和三个不同权限账号跑通并复测 CommunityIT。

### 3. 发布活动、报名和提交凭证

- [x] 在 `activity/ActivityIT.java` 验证重复报名、活动截止、活动取消、驳回重提和图片权限。取消前已提交记录可审核，取消后报名与新申报关闭，其他社区管理员直接读取图片被拒绝。
- [x] 创建 `activity/ActivityService.java`、`claim/ClaimService.java`、`proof/ProofController.java`、`V3__activities_and_claims.sql`。活动关联社区规则版本，提交时冻结系数、依据和积分参数。提供活动查询、编辑、取消、报名名单、报名、申报及撤回接口，报名至多一笔有效申报。上传校验实际图片类型和大小，私有文件凭授权读取。
- [x] 在 `admin/src/views/Activities.vue`、`Rules.vue` 实现发布、名单、规则编辑及公示依据。取消时写站内通知供居民读取。在 MySQL 跑通 ActivityIT。

### 4. 审核减排记录并入账

- [x] 在 `points/PointAwardIT.java` 断言基础 2、减排量 1.4、每千克 10，得 16；日余量 5 得 5；月余量 0 仍记减排量。验证重复通过、并发占额度、月底跨日审核以及提交后修改规则。
- [x] 创建 `points/PointAwardService.java`、`points/LedgerService.java`、`V4__points_and_quota.sql`。实现 `POST /api/admin/claims/{id}/decision`、`GET /api/me/ledger`、`POST /api/admin/point-adjustments`。事务内锁归属、申报、额度和账户，保存减排量、理论分、实发分、原因和业务来源。人工调分需理由，禁止扣成负数。
- [x] 在 `admin/src/views/ClaimReview.vue`、`PointAdjustments.vue` 展示原始申报、依据及计算明细。将 PointAwardIT 的结果与居民账本余额逐条核对。

### 5. 兑换、退回和领取实物奖品

- [x] 在 `reward/RedemptionIT.java` 用两个独立连接争一件库存，断言只创建一个成功订单；模拟响应丢失后同请求重试，断言同订单号；取消两次仅退一次分、一次库存。
- [x] 创建 `reward/RedemptionService.java`、`V5__rewards_and_orders.sql`、`admin/src/views/Rewards.vue` 和 `Orders.vue`。实现奖品维护、上下架，`POST /api/orders` 接收奖品编号和请求编号，订单快照固定积分价格及领取说明。扣分、扣库存和建单同事务。审核、取消、发放验证前一状态并记录操作人。
- [x] 运行 RedemptionIT；另验证余额不足和已下架均无副作用、已完成订单禁止取消、管理员只能发放自己社区的奖品。

### 6. 居民端本地预览与兑换联调

- [x] 在 `resident/tests/resident-flow.test.ts` 覆盖未加入社区、照片权限被拒后选图重试、兑换超时继续沿用原请求编号、退出后清掉会话。
- [x] 建立 `resident/src/pages.json`、`manifest.json`（同在 src 下）、`resident/src/api/client.ts`，实现注册与个人资料、社区申请、活动列表及详情、报名申报、审核状态、积分流水、奖品、订单和领取状态页面。首页显示当前社区；后端返回的实际入账额用于结果页。
- [x] 运行两个前端的单元测试及资源构建；配置测试服务地址，在 iPhone、Android 各走一次报名至领取，保存系统版本、构建编号和订单编号。缺少设备时先完成其余验证，将对应真机项保留待测。

### 7. 安全切换社区

- [x] 在 `membership/TransferIT.java` 测试有待审申报或未完订单无法申请，申请后新增兑换会阻止审批，驳回或撤回不改变归属，并发审批与下单不能留下未结旧单。
- [x] 在 `membership/TransferService.java` 提供转入预览、申请、撤回及目标社区审批；`resident/src/pages/community/transfer.vue` 展示原余额及影响。通过事务内重检未完事项，关闭旧关系、取消未结束报名、归档旧账并开新账。旧账读取按本人历史关系授权，所有写操作校验当前关系。
- [x] 运行 TransferIT，额外断言 A→B→A 有三个独立账本，新账为零且只能在当前社区兑换。

### 8. 公告、统计、对账及导出

- [x] 在 `report/ReportingIT.java` 用两个社区、完成及取消订单构造固定样本。断言实际发分量等于奖励流水、完成兑换不计取消、居民仅见本人统计、跨社区导出被拒。
- [x] 创建 `report/ReportController.java`、`notice/NoticeService.java`、`V6__notices_audit.sql`，接入各业务的操作日志。实现社区公告、个人和社区时间范围看板、积分流水和订单导出；成员数标注统计时点、趋势按行为发生日聚合。
- [x] 在 `admin/src/views/Dashboard.vue`、`Announcements.vue`、`OperationLogs.vue` 和 `resident/src/pages/overview/index.vue` 接入报表与公告，运行 ReportingIT 并将导出和图表与样本核对。

### 9. 居民注销与凭证清理

- [ ] 在 `account/DeletionIT.java` 验证重新认证、预览各期余额和未完事项、重复确认、注销与领取并发、存储清理失败后重试。
- [ ] 实现 `account/AccountDeletionService.java`、`V7__deletion_cleanup.sql`、`resident/src/pages/account/delete.vue`。事务内撤回未结申请、取消未领取订单并退分退库存、记录余额放弃、解除归属、使会话和授权读取失效。去标识账务记录并清理个人资料，持久化图片删除任务，按发布方确定的必要留存期限配置清理策略。
- [ ] 运行 DeletionIT，复验旧令牌和图片链接失效、清理任务可恢复、历史合计可对账。对照实际处理生成隐私说明。

### 10. 本地启动、集成验收与交付

- [ ] 建立 `deploy/nginx.conf`、`deploy/env.example`、`release/device-checklist.md`、`release/store-submission.md`。在隔离环境从空库部署 HTTPS 服务与管理后台，完成备份恢复，重跑后端全套 `.\mvnw.cmd verify`、前端测试和构建。
- [ ] 用发布方标识和签名配置生成 iOS 构建和 Android 签名包。iOS 上传 TestFlight；Android 依渠道生成 APK 或 AAB，验证签名、安装或测试分发。复核正式包指向正式服务，记录构建号与提交版本。
- [ ] 在两类真机验证登录、选图权限拒绝与恢复、弱网、兑换、转社区、历史账本和注销。商店材料包含截图、支持与隐私链接、数据披露、可用审核账号及示例社区。核实发布地区、具体商店、账号授权和适用要求后，由获授权发布方提交，分别跟踪受理、审核结果和可下载链接。

## 里程碑

任务 1–6 交付可操作的双端兑换流程，任务 7–9 完成已确认的社区运营与账号生命周期，任务 10 完成发布验收。Windows 可先搭建后端和两个前端；JDK 21、测试库连接、移动构建工具、真机和商店账号在首次使用前分别验证。任务 1、2 已通过独立复核。最近一次回归包含 8 项 MySQL 集成测试，后台另有 2 项导航测试，Vite 生产构建已通过。已在 Chrome 通过真实后端走通负责人提交入驻、平台审批、管理员审核居民加入，并核对了新账户余额为零。双端真机验收待执行。

## 2026 年 12 月 9 日执行调整

依用户最新指示，任务 6 改为居民端 uni-app 本地 H5 预览，在电脑浏览器完成真实业务联调并提供局域网 iPhone 访问方式。任务 10 当前实施本地启动脚本、开发数据与操作说明、后端全套测试及两个前端构建和浏览器完整流程验收。原任务中的发布与签名步骤保留作为后续工作，当前交付按本节验收。任务 5 已通过 8 项兑换回归和复审，之前全量回归 29 项通过，最新修复新增了同管理员并发订单用例。
