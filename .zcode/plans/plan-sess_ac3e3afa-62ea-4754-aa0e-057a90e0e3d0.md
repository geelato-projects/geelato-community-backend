## Context

平台各登录端点(user/login、login/anonymous、oauth2/login、miniapp login/bind、switchIdentity)返回的 LoginResult 缺少 roles/orgs/tenants/companyName/delegate 等字段,与 /api/user/info 不一致,前端登录后被迫二次调 /user/info。目标:统一为与 user/info 同构的完整 LoginResult(字段只增不减,旧前端兼容)。已确认顺带修复两项安全问题:P1 delegateAs 裸实体泄露密码哈希+盐;P3 doLogin 顶部匿名门禁误伤正常登录 + /login/anonymous 缺 @IgnoreVerify。

P2(JWT claim 明文密码,JWTAuthController.java:126)为架构级问题,**本次不动,单独立项**。

## 改动

### 1. CurrentUserProfileService 抽出可复用组装方法
`geelato-web-platform/src/main/java/cn/geelato/web/platform/srv/auth/service/CurrentUserProfileService.java`
- 新增 `buildProfile(meta.User user, String sessionOrgId, String sessionTenantCode, String token, String delegateUserId, String delegateUserName)`:现 getCurrentUserInfo 第 35-75 行主体逻辑(formatLoginResult → delegate 回填 → orgs 查询并按 sessionOrgId 选主组织 → companyName/companyExtendId → tenants → populateRoleInfo)搬入。
- `getCurrentUserInfo` 改为:重查 user(保留,防会话缓存陈旧)→ 从 securityUser 取 orgId/tenantCode/delegate 字段 → 委托 buildProfile。

### 2. JWTAuthController(`geelato-web-platform/.../srv/auth/JWTAuthController.java`)
- **doLogin(80-141)**:`anonymousOption` 门禁(82-84)移入 anonymousMode 分支内(P3);成功路径 134 行 `formatLoginResult` 改调 `currentUserProfileService.buildProfile(loginUser, loginUser.getOrgId(), loginUser.getTenantCode(), token, null, null)`。
- **loginAnonymous(75)**:补 `@IgnoreVerify`(与 /login 一致,否则无 token 请求被拦截器 401)。
- **switchIdentity(143-175)**:改调 buildProfile(user, 选中的 orgId, 选中的 tenantCode, token, SecurityContext 当前的 delegate 字段),删除 161-173 手工组织回填(buildProfile 已覆盖)。
- **delegateAs(206-241)**:返回类型改 `ApiResult<LoginResult>`,240 行改 `ApiResult.success(LoginResult.formatLoginResult(targetUser), ...)`(P1,前端可见字段不减少,password/salt 不再出参);targetUser 仍用于建 DelegateSession。

### 3. OAuth2Controller(`geelato-web-platform/.../srv/auth/OAuth2Controller.java`)
- login(34-55):解析出 user 后按其 id 本地重查 `dao.queryForObject(User.class, "id", ...)` → buildProfile;id 缺失时硬失败,报"SSO 返回数据缺少用户标识"。

### 4. 小程序 WeixinMiniAppLoginService(`geelato-web-platform/.../srv/weixin/miniapp/service/`)
- buildLoginResult(289-333):22 行逐字段拷贝替换为 `buildProfile(...)` → 静态工厂 `MiniAppLoginResult.of(full)`(BeanUtils.copyProperties,新增字段自动覆盖)→ 签发 token(TTL/anonymousPwd payload 逻辑不变)→ setExpiresIn → enhancer。
- `MiniAppLoginResult.java`:加 `public static MiniAppLoginResult of(LoginResult base)`。

### 5. 不动的部分
- `/api/user/info`(已是全量)、`/api/sys/getUserInfo`(遗留端点,保持现状)、miniapp pre-bind(已脱敏,不属登录返回)、P2 JWT 明文密码 claim、手机号/邮箱明文(两接口现状一致,如做脱敏须同步另议)。

### 6. 文档同步
`website/official-docs/zh-cn/api/srv/auth.md`:各登录端点与 delegateAs 的返回说明补 roles/orgs/tenants/delegate 字段、delegateAs 返回类型改 LoginResult;英文镜像 `i18n/en/.../current/api/srv/auth.md` 先 grep 确认该节存在才同步(不整页补译)。

## 验证
1. 编译:`mvn compile -pl geelato-web-platform -am`(增量,避 IDE 锁 target)。
2. 冒烟(启动 geelato-web-quickstart,curl):
   - POST /api/user/login → data 含 roleIds/roleCodes/orgs/tenants/companyName/delegate 字段,响应 JSON 无 password/salt 字样;
   - GET /api/user/switchIdentity?org=... → 同上;
   - GET /api/user/delegateAs?targetUserId=...(需代办关系数据)→ 返回 LoginResult,无 password/salt;
   - miniapp login(调试 debug 账号路径)→ 全字段 + expiresIn + SPI 扩展;
   - 设 GEELATO_ANONYMOUS_ENABLED=false 后 /api/user/login 正常密码登录不再被"不允许匿名登录"拒绝;
   - diff login 与 /api/user/info 的字段名集合,应一致(除 miniapp 的 expiresIn/扩展)。