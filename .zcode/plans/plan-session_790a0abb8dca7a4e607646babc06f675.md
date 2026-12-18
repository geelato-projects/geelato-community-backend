# 归档数据源请求级切换——修订版 2（properties 配置数据源 + 框架/平台分层）

## 分层与配置原则（两轮裁定合并）

- **框架层（geelato-orm）只提供中性"请求级数据源覆盖（可只读）"能力，零归档字眼；geelato-core 零改动**
- **归档语义全部在平台层（geelato-web-platform）**
- **归档数据源在 application.properties 配置，键风格对齐 secondary**（`spring.datasource.archive.*`），不走 platform_dev_db_connect 表；由平台层构建 Hikari 池，经 `DynamicDataSourceRegistry.registerDataSource(key, DataSource)`（orm:185-195 公开通道，javadoc 明确适用于 properties 配置场景）登记为保留键 **"archive"**

## 一、框架层：geelato-orm（中性能力，无新配置）

### 1. 新增 `cn.geelato.datasource.DataSourceOverrideContext`
- ThreadLocal 持有 `DataSourceOverride(connectId, readOnly)`；静态 API：`set / current / clear`
- 同包静态解析辅助（读 `MetaManager.singleInstance()`，与拦截器消费 DataSourceManager 单例的现有风格一致）：
  - `isUnclaimed(entityName)`：TableMeta.connectId 为空 且 catalog 为空或 "none"（有 catalog 值的实体即使映射缺失也算显式归属，不切）
  - `resolveOverrideKey(entityName)`：覆盖未设置或实体非"无归属"→ null；否则返回覆盖 key

### 2. `DataSourceInterceptor` 两处增强
- **路由兜底**：`resolveDataSourceKey` 中实体映射未命中后、原默认兜底链之前，先问 `resolveOverrideKey`（无归属实体在覆盖期路由到覆盖 key；显式归属实体语义不变）
- **写保护**：`aroundDaoMethod` 中，覆盖存在且 readOnly && Dao 写方法（按 cn.geelato.core.orm.Dao 写方法名精确集合匹配）&& 无归属实体 → 抛异常（中性文案："当前请求已切换至只读数据源 {key}，禁止写操作：{entity}.{method}"）。一处拦截覆盖全部写路径；显式归属实体写放行

### 3. `AbstractExecutionStrategySupport.resolveEntityConnectId` 一处增强
- `metaManager.resolveConnectId` 返回 null 后问 `resolveOverrideKey`——MQL 执行器链（query/save/delete 的 withDataSource 解析）与拦截器链行为一致

## 二、平台层：geelato-web-platform（归档语义，单个 AutoConfiguration）

新增 `cn.geelato.web.platform.boot.ArchiveQueryAutoConfiguration`（仿 AuditLogAutoConfiguration 注册模式），内含两类 bean：

### 1. 归档数据源 bean（条件装配）
- `@ConditionalOnProperty(prefix="spring.datasource.archive", name="jdbc-url")`——**配置即准入，未配置不建任何东西，无独立开关**
- 新增 `ArchiveDataSourceProperties`（镜像 secondary 的 AbstractDataSourceProperties 字段族：jdbc-url/username/password/driver-class-name + 池参数带默认值，池名默认 "ArchivePool"；保活/探活参数沿用同套默认哲学）
- 构建 `HikariDataSource`（照 FrameworkJdbcAutoConfiguration.buildHikariDataSource 的 new+set 风格）并 `dynamicDataSourceRegistry.registerDataSource("archive", ds)`（启动即注册，池实例本身即建，非懒建——与 primary/secondary 同级固定数据源语义）

### 2. `ArchiveQueryFilter`（无条件注册，FilterRegistrationBean order=5：审计3、实验4 之后）
- 读请求头 `X-Gl-Archive-Query`（true/1/on 不区分大小写）
- 头存在：`registry.containsDataSource("archive")` 为真 → `DataSourceOverrideContext.set("archive", true)`（只读）；为假 → **硬失败**，消息明确"请求了归档查询模式但未配置 spring.datasource.archive.jdbc-url"
- finally `clear()` 防线程池串号
- 上一版的 `geelato.platform.archive-query.connect-id` 属性**删除**——jdbc-url 配置本身即唯一准入

### 3. `BaseService.pageQueryModel / queryModel` 守卫
- 两路径走 primaryDao 不路由，归档模式下会静默读主库形成假象 → 硬失败："归档查询模式下该端点不支持，请走 /meta/list"（判定 = 覆盖生效 && isUnclaimed）
- create/update/isDelete 不重复加——拦截器写保护已覆盖

## 三、生效链路（已验证的自然成立项）
- /meta/list 主链（RuleService→dynamicDao）、MetaFactory 流式 API、Graal DaoService：拦截器+执行器两处兜底自动切换到 "archive" 键
- DynamicRoutingDataSource.ensureDataSourceExists("archive")：targetDataSources 未含时从 Registry 取（registerDataSource 直接存实例，立即可得）
- 平台实体（catalog=platform→primary）、platform-log/email 等显式归属实体：保持原路由
- 租户/数据权限注入只读 ThreadLocal，归档查询同样生效；引擎/调度/异步线程无覆盖上下文天然回退；DSL 显式 useDataSource 仍最高优先
- p6spy：SQL 日志经 dynamicDataSource bean 代理捕获，归档库查询同样记录

## 四、v1 约束（写入文档）
1. **归档库 dbType 须与主库一致**（同构镜像本就如此）：方言按主库解析（"archive" 键无 DataSourceManager 配置行，resolveEffectiveDbType 落到主库探测）
2. **"archive" 为保留键**：勿用作 platform_dev_db_connect 行 id（refreshAllDataSources 会覆写同名注册）
3. 事务内切库失效（tx-routing 已知未修缺陷）：归档模式按只读设计，/meta/list 无事务，风险有限
4. tree.sql 等跨平台表 join 的模板查询：主实体切归档后 join 平台表硬失败（归档库无该表）——明确报错优于静默
5. 手工 `new Dao(...)` 非 Spring 调用点维持现状

## 五、二期接缝（本次不实现）
- 覆盖机制对 dbType 无感知：届时 DataSourceFactory/或本 AutoConfiguration 加 dbType=mongodb 分支 → CalciteMongoDataSource（jdbc:calcite:lex=MYSQL + MongoSchema，不走 Hikari）
- 前置依赖：引擎侧 MongoArchiveChannel 写通道（geelato-archive-engine 二期），否则归档库无数据可读

## 六、测试与验证
- geelato-orm：DataSourceInterceptorTest 增补——覆盖路由（无归属切/显式归属不切）、readOnly 写硬失败、无覆盖行为不变；执行器 override 兜底单测
- geelato-web-platform：ArchiveQueryFilterTest——开/关/未配置硬失败/finally 清理；ArchiveQueryAutoConfiguration 条件装配测试（有/无 jdbc-url）
- 等价性 IT（部署环境补）：同一实体 /meta/list 带/不带 header 对比归档库直查
- 构建：`mvn compile -pl geelato-orm,geelato-web-platform -am`（增量编译，避免 clean 的 IDE 文件锁）

## 七、配置样例与文档
- quickstart `application.properties` 注释样例：
  ```
  # spring.datasource.archive.jdbc-url=jdbc:mysql://localhost:3306/geelato_archive
  # spring.datasource.archive.username=...
  # spring.datasource.archive.password=...
  ```
- website/official-docs/zh-cn/platform-capabilities/data-archive.md 增"归档数据在线查询（请求级切换）"节；改前先查英文镜像对应节，有则同步
- 前端契约（geelato-front 独立仓库，另行实施）：归档浏览模式下 HTTP 拦截器统一注入 `X-Gl-Archive-Query: true`