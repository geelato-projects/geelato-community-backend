# 用户公司归属（companyId/companyName/extendId）全面检查与修复方案

## 一、扫描结论（对照你的三条结构规则）

**已符合规则的部分**
- 运行时 `OrgRelationResolver.resolveCompanyId`（geelato-core）：沿 pid 递归找 type=company，判定正确（仅兜底语义需统一，见下）。
- SQL 递归 CTE（`PlatformEnvStore.SQL_USER_ORGS`、`UserIdentityQueryService.queryOrgTreeInfoByIds`）：自根向下传播 company_id/company_extend_id，语义同规则 2。
- 登录基线 `EnvManager.loadUserOrg:181`：`user.extendId = 默认部门所属公司的 extend_id`，取值正确。

**发现的缺陷（本次全修）**
1. 【核心·你已指出的】`DefaultSecurityInterceptor` 私有 `setupOrgInfo(User,orgId)`（:476-486）：切换身份只设 orgId/deptId/buId/companyId，**不设 extendId、companyName、orgName、buName** → `#currentUser.extendId#/companyName` 停留在默认部门的公司。
2. 匿名认证路径（:303-307）连 companyId 都不设。
3. 取值语义三处不一致：①resolver 找不到 company 回退顶层祖先 id；②`OrgService.getCompany` 把 root 也算公司、无结果返回 null；③SQL CTE 严格 company、无则 NULL。**已裁定统一为「company 优先+顶层兜底」**。
4. OrgProvider 体系整体取不到 extendId：security 侧 `Org` 实体无 extendId 字段、`DBOrgSnapshotLoader` 不查 extend_id、接口无 `getCompanyExtendId/getCompanyName`。
5. `User.setupOrgInfo`（User.java:118-137）与 `DefaultUserOrgInfoEnricher` 均不设 extendId → OAuth2/企微/委托代办路径无 extendId。
6. 【串号】各认证路径原地修改 EnvManager 30 分钟缓存的共享 User 实例（tokenContextCache 多个 entry 引用同一对象）→ 同用户多 token 切不同部门并发互相覆盖；`applyDelegation` 把 delegateUserId 写进目标用户缓存实例。**已裁定一并修（克隆）**。
7. `CurrentUserProfileService:62` isNotBlank 写反：companyExtendId 有值才回填、空值不回填，应为 isBlank。
8. `switchIdentity` 响应的 companyId=platform_user.bu_id（旧组织口径）。**已裁定改为按切换后组织计算**。

**观察项（仅报告，不改）**：tree.sql 的 extend_id 语义是"自身优先、否则公司"，与 UserOrg.extendId（纯公司）同名不同义（仅组织树展示用）；CTE 锚点要求根节点 status=1 且 pid IS NULL，断链组织不入树；`$ctx.xxx` 模板变量不支持 companyId/extendId（权限过滤走 `#currentUser.*#`，已支持）；快照加载路径（DBUserSnapshotLoader）不设 user.defaultOrg。

## 二、修改清单

### 1. geelato-security
- `Org.java`：新增 `private String extendId`。
- `OrgProvider.java`：新增 **default** 方法 `getCompanyName(orgId)`、`getCompanyExtendId(orgId)`（default 实现经 getCompanyId+getOrg 推导，保证兄弟仓库（geelato-authorization 等）自有实现类源码兼容；仅增量加字段/方法，无破坏性变更）。
- `User.java` `setupOrgInfo`：补 `this.extendId = orgProvider.getCompanyExtendId(this.orgId)`；companyName 改用 `getCompanyName`（单次解析）。

### 2. geelato-core
- `OrgRelationResolver`：抽取 `resolveCompanyOrg(orgId)` 返回公司 Org（严格 type=company，找不到回退最顶层祖先，保持现行为）；`resolveCompanyId` 与新增 `resolveCompanyExtendId` 均基于它——保证 companyId 与 extendId 永远描述同一个组织。
- `DefaultOrgProvider`：override `getCompanyName/getCompanyExtendId` 走 resolver 单次解析。
- `DefaultUserOrgInfoEnricher`：`enrich(User)` 补 user.extendId；`enrich(UserOrg)` 补 userOrg.extendId（= 所属公司 extendId）。

### 3. geelato-web-platform
- `DBOrgSnapshotLoader`：select 增加 extend_id 并映射到 Org.extendId。
- `OrgService.getCompany`：对齐「company 优先+顶层兜底」——去掉 root 特判（root 经顶层兜底自然返回），找不到 company 时返回最顶层祖先而非 null（不存在 id 仍返回 null）。消费方（setUserOrg/resetCompany/setCompany/EncodingService）随之与运行时口径一致。
- `PlatformEnvStore.SQL_USER_ORGS` 与 `UserIdentityQueryService` 的递归 CTE：锚点增加 root_id/root_name/root_extend_id 透传，最终 `COALESCE(company_id, root_id)`、`COALESCE(company_extend_id, root_extend_id)`（company_name 同理）——与 Java 侧兜底语义对齐。
- `CurrentUserProfileService`：:62 isNotBlank → isBlank，修复空值不回填。
- `JWTAuthController.switchIdentity`（:142-161）：用已查出的 userOrgList 匹配切换后 orgId，回填响应的 orgId/orgName/companyId/companyName/companyExtendId（companyName 按 companyId 查 Org 补齐），不再用 bu_id 旧口径。login 响应不动（其 token orgId 即 DB 默认组织）。

### 4. geelato-web-common — DefaultSecurityInterceptor（核心修复）
- 私有 `setupOrgInfo(User,orgId)` 补齐：`orgName/companyName/buName/extendId`（buName 镜像 companyName，与 User.setupOrgInfo 现有约定一致）。
- 匿名路径（:303-307）改为复用该私有方法，补上 companyId 等全部字段。
- **克隆修复**：新增私有 `copyOf(User)`（Spring BeanUtils 浅拷贝，集合只读共享），在五个认证路径（tryJwtAuthenticate/tryAnonymousAuthenticate/tryExtendKeyAuthenticate/performOAuth2Login/applyDelegation）中，拿到 `InitCurrentUser` 返回的共享实例后**先克隆再修改**；SecurityContext 与 tokenContextCache 均持有克隆体，EnvManager 缓存保持纯净。tryRestoreFromCache 无需改（还原的已是各自 token 的克隆体）。

### 5. 单元测试
- geelato-core 新增/扩展 `OrgRelationResolverTest`：链中命中 company / 无 company 回退顶层 / 未知 orgId 返回空 / extendId 与 companyId 同源。
- `DefaultUserOrgInfoEnricher` 用假 OrgProvider 验证 extendId 回填（User 与 UserOrg 两入口）。

## 三、验证
1. 增量编译（防 SNAPSHOT 过期带 -am，不用 clean 防 IDE 文件锁；按记忆文件补 Unix 风格 PATH 前缀）：
   `mvn -pl geelato-security,geelato-core,geelato-web-common,geelato-web-platform -am compile` + 跑新增单测。
2. 冒烟（如本地环境可用）：登录 → switchIdentity 到另一公司下的部门 → 请求带 `#currentUser.extendId#` 数据权限的列表接口，检查 p6spy SQL 日志中替换值= 新部门所属公司的 extend_id；同用户双 token 切不同部门并发请求验证互不串号。

## 四、明确不改
- `EnvManager.loadUserOrg:181` 保留（默认组织基线，克隆后不再被切换污染）。
- tree.sql 的 extend_id 展示语义、CTE 根节点 status=1 锚点限制、`$ctx.xxx` 变量集、快照路径 defaultOrg 为空——保留现状并在交付说明中列出。
- 文档无需改动（占位符集合与用法未变，仅取值正确性修复）。