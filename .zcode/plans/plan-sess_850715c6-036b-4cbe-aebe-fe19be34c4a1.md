## Context

`/api/meta/list`（e=v_il_eco_analytic_stats）在 RisingWave 数据源上报 `sql parser error: expected an expression, found: ,`。SQL 构造按 mysql 方言生成了反引号别名，而路由按 connectId 正确切到了 RisingWave（PG 协议）——方言与执行库脱节。

根因（两处，需都修）：
1. `MetaReflex.getEntityMetaByView`（geelato-core `MetaReflex.java:227-232`）让视图实体的 `TableMeta.dbType` 无条件继承主体实体（MySQL 源表 → "mysql"）；`MetaBaseSqlProvider.resolveEffectiveDbType`（`MetaBaseSqlProvider.java:484-487`）中 TableMeta.dbType 优先级第一，压过按视图自身 connectId（=RW 引擎连接，db_type=risingwave）的解析。
2. `MetaBaseSqlProvider.resolveDbTypeByConnectId` 依赖 `DataSourceManager.dataSourceConfigMap`，该快照仅在启动时加载一次（`BootApplication.java:60`），运行期新建的 RW 连接查询不到 → 兜底 primary（mysql）。

`db_type=risingwave` 本身注册正确（`RisingWaveDbTypeContributor` → `Dialects.registerAlias`），修复后方言解析将正确取到它。

## 修改内容

### 1. 视图实体 dbType 继承改为条件继承（主修复）
`geelato-core/src/main/java/cn/geelato/core/meta/MetaReflex.java`（~227-232）：
- 仅当 `view.getConnectId()` 为空时才继承主体实体的 dbType（保留老数据兜底语义）；
- 视图有自身连接（物化副本行 connect_id=引擎连接）时不继承，dbType 留空，让 `resolveEffectiveDbType` 走 connectId 分支按执行连接解析方言。

### 2. normalizeDbType 接入方言别名注册表
`geelato-core/src/main/java/cn/geelato/core/sql/provider/MetaBaseSqlProvider.java`（`normalizeDbType`，542-560）：
- contains 链（处理 JDBC product name）之后追加 `Dialects.lookUp(normalized)`：命中别名返回家族值（risingwave→postgresql），未命中保持原值。使 family 分支（如 `Dialects.dbViewSql`）与引擎别名注册一致。

### 3. DataSourceManager db_type 快照自愈
- `geelato-core/.../ds/spi/DataSourceDefinitionLoader.java`：加 `loadOne(String key)`（default 返回 null）。
- `geelato-web-platform/.../ds/support/DefaultDataSourceDefinitionLoader.java`：改为自持 `primaryJdbcTemplate`（对齐 `PlatformDynamicDataSourceDefinitionLoader` 的注入方式），实现 `loadOne`（`SELECT * FROM platform_dev_db_connect WHERE id = ?`）。
- `geelato-core/.../ds/DataSourceManager.java`（`getDataSourceDbType`，63-70）：快照 miss 时调用 `definitionLoader.loadOne(connectId)` 实时补载并写回 configMap；确认不存在的 connectId 记入内存 set，避免坏 id 反复打库。

## 验证

1. 单测（geelato-core）：
   - `getEntityMetaByView`：视图 connectId 有值 → dbType 为 null；connectId 为空 → 继承主体 dbType。
   - `normalizeDbType("risingwave")`（别名注册后）→ "postgresql"。
   - `DataSourceManager.getDataSourceDbType` 快照 miss 时补载命中。
2. 构建注意：不用 IDE 直接跑（ECJ 毒字节码史），用 `mvn compile`（增量，避开 Windows clean 锁）；涉及 core 需 `-am` 连带。
3. 端到端冒烟：重启 quickstart 后请求 `/api/meta/list e=v_il_eco_analytic_stats`，p6spy 日志中 SQL 别名应为双引号（`biz_type "bizType"`），查询返回数据、无 XX000 异常。