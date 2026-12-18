# parseDBMeta 启动耗时 104 秒：根因确认 + 观测补齐（本轮不改解析行为）

## Context（根因结论，已由日志取证闭环）

用户启动日志 `parse meta data in database...` → `DynamicDaoFieldProcessor` 间隔 ~104s。取证结论：

- 链路：`MetaConfiguration.setApplicationContext` → `MetaManager.parseDBMeta()`（geelato-core）→ `DefaultMetaStore.load()`（geelato-web-platform）发起 **5 条并行 `select *` 全表查询**（platform_dev_table / column / view / table_check / table_foreign，`MetaDaoSql.java:19-39`），`CompletableFuture.allOf().join()` 阻塞 main 线程。无 N+1、有连接池、该代码自 2026-08-14（7e5ac848）未改。
- 劣化时间线（/d/log/startup）：11-06 = 4s；**11-20 23:02 = 1s**；**11-25 18:02 = 105s**；11-27 四次启动全部 ~100s，`meta-store-load` 线程触发 **Hikari 连接泄漏告警**（>60s）：慢的是 `load$1`（DefaultMetaStore.java:62，platform_dev_table，含 view_sql longtext）与 `load$3`（:66，platform_dev_view，含 view_construct mediumtext + view_column json）；列/检查/外键三张小字段表均 <60s。
- 代码未变而 1s→105s ⇒ **数据侧或远端库劣化**（共享库 47.115.225.236:5310，WAN）。带大字段的两表慢、行数最多的 column 表不慢 ⇒ 疑似按传输字节受限。
- 观测盲区实锤：该链路**零计时日志**；且 primaryDao 的 JdbcTemplate 绕过 p6spy 装饰（三天 /d/log/sql 中 `platform_dev_*` 0 命中，同期其他查询正常落盘）——5 条 SQL 完全不可见。

用户决策：**本轮仅补观测、不裁剪不改解析行为**；计时与 p6spy 盲区都修；数据侧我出脚本、用户审阅后自行执行。裁剪/惰性补装方案留待数据确认后下一轮。

## 改动内容

### 1. 计时日志（INFO，风格随现有英文小写）
- `geelato-web-platform/src/main/java/cn/geelato/core/meta/support/DefaultMetaStore.java`：`load()` 五个分支各自记录 `label、rows、cost=ms`（queryForList 前后取时），`allOf` 后记总耗时。类新增 slf4j logger。
- `geelato-core/src/main/java/cn/geelato/core/meta/MetaManager.java`：`parseDBMeta`（L127-173）结束时记总耗时 + table/column/view 注册行数。
- 注释按用户偏好：不加或一行封顶。

### 2. p6spy 盲区修复（primaryDao 可见性）
- 排查装饰链路：quickstart 用 `decorator.datasource.p6spy.*`（geelato-orm 的 `P6SpyDefaultsEnvironmentPostProcessor` 提供缺省），而 `FrameworkJdbcAutoConfiguration`（geelato-framework-starter）按 `spring.datasource.primary.*` 手工建 HikariDataSource bean，未被装饰——实现期先确认装饰点（datasource-decorator 的 BPP 作用范围 / geelato-orm Registry 建池是否已包 p6spy），再对 `primaryDataSource` 做带**防双包**守卫的 p6spy 包装。
- 验收：启动后 `/d/log/sql/yyyy-MM-dd.0.log` 能看到 5 条 `platform_dev_*` SQL 及 `took` 耗时。

### 3. 数据侧诊断脚本（新文件，用户审阅后自行执行）
- 新建 `docs/diagnosis/platform-dev-meta-slow-2026-11-27.sql`（根 docs/ 不属文档站，安全）：
  - 只读测量段：五表 `COUNT(*)`、`SUM(LENGTH(大字段))`、`information_schema.tables` 的 data_length；`performance_schema.events_statements_summary_by_digest` 中两条慢查询的 SUM_TIMER_WAIT（区分服务端执行 vs 网络传输）；`SHOW CREATE TABLE` 查索引。
  - 清理段（注释态给出模板）：先把目标行备份到 `platform_dev_*_bak_20261127` 临时表再 DELETE，具体条件等测量数字出来后补全。
- 实现期我会先用只读测量段直接连库跑出数字（mysql 客户端在 `C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe`，凭据取 GEELATO_PRIMARY_* 缺省），形成诊断报告随脚本一起交付；写操作一律不做。

## 不做的事（明确边界）
- 不改 MetaDaoSql 的 `select *`、不做列裁剪/惰性补装（用户已选"仅观测"，下一轮凭数据再定）。
- 不动运行期 refresh N+1（loadByEntityName 每实体 5 次串行查询）——另行立项。

## 验证
1. 增量编译：`mvn -pl geelato-core,geelato-web-platform,geelato-framework-starter compile`（IDE 锁 target 时改用单模块；警惕 ECJ 陈旧字节码，异常时 clean）。
2. 以现有环境变量启动 quickstart（连远端库）：
   - startup 日志出现 5 条分支 `cost=` + parseDBMeta 总耗时与行数；
   - `/d/log/sql` 当日文件 grep `platform_dev_` 有 5 条带 `took` 的记录；
   - 解析总耗时不因加日志明显变化（预期仍 ~100s，本轮不修速度）。
3. `GEELATO_SQL_LOG_ENABLED=false` 场景仅关闭 p6spy 日志，计时日志不受影响。
4. 交付物：诊断报告（行数/字节/服务端 vs 端到端耗时）+ 清理脚本，等用户审阅执行后再议第二轮优化。