# 复用委托代办的身份让渡语义:引擎保存时生效身份=参与者,平台零改动

## 调查结论(既有委托机制,以代码为准)
- `DelegateSession`:origin=代理人(实际操作人)→注入 delegateUserId/Name;target=委托人(生效身份)→currentUser 按此加载,数据权限与行级审计按 target 计算。
- `applyDelegation`(DefaultSecurityInterceptor:166-190):currentUser←target;delegateUserId/Name←origin;token 不变。
- 契约(User.java:46-49):creator/updater=生效身份(委托人);delegate 字段=实际操作人(代理人),供审计区分"谁代替谁"(AuditContextProvider 消费)。

## 引擎映射(与委托代办同构)
- 生效身份/审计归属(委托人)= 求解出的参与者;
- delegateUserId/delegateUserName(实际操作人)= 引擎系统身份。
- 引擎保存时切换 currentUser 到参与者 → 现有填充规则自然填出参与者;**geelato-web-platform 填充器、geelato-security 全部零改动**。

## 改动

### 1. geelato-exception
- `EngineContextExecutor` 新增 `withParticipantPrincipal(userId, userName, task)`:
  - 前置校验当前上下文为系统主体,否则 IllegalStateException(硬失败);adminScan 场景由下条保证;
  - 新建 User(userId/userName,delegateUserId/Name=SYSTEM_USER_ID/NAME,非 systemPrincipal),setCurrentUser,try/finally 恢复原系统用户——全新实例,无共享污染,租户上下文保持规则租户不变(tenantCode 填充正确);
  - 包裹范围仅覆盖 `MetaFactory.save` 单条语句,包裹内不做查询(避免数据权限按参与者身份过滤)。
- `InstanceLifecycleService.upsertInstance`:新建实例 insert 与续期 patch 的 save 以参与者身份包裹;`appendHandle`/`publish` 留在包裹外(引擎身份);fillAudit 参与者赋值保留(无填充器精简宿主下兜底,值一致)。
- `ScanRunner.runOneScanSync`(adminScan)改 `withSystemContext` 包裹,保证引擎执行一律系统主体前置。

### 2. geelato-alert
- 新增 `engine/support/AlertContextExecutor`(镜像 exception 实现):
  - `withContext(tenantCode, task)`:注入 systemPrincipal 系统用户 system/告警引擎 + 规则租户,finally 清理——顺带修复告警记录 creator/tenant_code 落 null;
  - `withParticipantPrincipal(userId, userName, task)`:同上语义。
- 包裹落库单元:`AlertSourceScanner.scanNew` 的 `grouper.accept`、`resolveChunk` 的 `acceptResolve`、`scanGroupClosure` 的 `onRecovered`、`RepeatScanner`/`ScheduleRunner` 落库处,按规则租户建立系统上下文;EVENT/RESOLVE 源行含 `participant_id/participant_name` → 保存时生效身份=源实例参与者(委托字段=告警引擎);SCHEDULE 无源 → 保持 system 身份。
- 接收人清单仍走既有 `receiver_ids/receiver_names`,DeliverEngine 不改。

### 3. 注释与文档
- `User.delegateUserId` 注释补一句:系统主体代替人操作时同语义适用(生效身份=被代表人,委托字段=系统主体)。
- docs 有委托代办相关页则补引擎场景说明(先 grep 中英镜像,存在才同步)。

### 4. 测试
- `EngineContextExecutor`/`AlertContextExecutor` 单测:身份切换/恢复、委托字段=引擎身份、非系统主体硬失败、异常出口恢复。
- 平台填充器测试不动(零改动即为委托代办回归护栏)。

### 5. 验证
- 增量 `mvn compile`(勿 clean)。
- quickstart 开引擎开关跑 SCAN 规则:新建实例 `creator=participant_id`、续期后 `updater=participant_id`;scan log/handle `creator=exception-engine`;`platform_alert` EVENT/RESOLVE 记录 `creator=源实例participant_id`、`tenant_code=规则租户`(不再是 null)、`delegate 字段语义核对`(如查询审计);SCHEDULE 记录 `creator=system`;委托代办会话行为零变化(平台无任何改动)。
- 无 DDL 变更。

## 与上一版方案的差异(纠错)
上一版"引擎保持生效身份、参与者放 delegate 字段、改 filler 取值规则"——与既有委托机制方向相反(delegate 字段=实际操作人,不是归属人)。本版对齐机制:生效身份=归属人(参与者),delegate=实际操作人(引擎),平台零改动,爆炸半径收敛到两个引擎模块。