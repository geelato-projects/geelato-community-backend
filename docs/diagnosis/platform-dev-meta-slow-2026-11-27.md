# parseDBMeta 启动耗时 ~104s 诊断报告（2026-11-27）

## 现象与取证

启动日志 `parse meta data in database...` → `DynamicDaoFieldProcessor` 间隔 ~104s。
本地 `/log/startup` 多日对比：

| 日期 | parseDBMeta 耗时 | Hikari 泄漏告警（>60s） |
|---|---|---|
| 11-06 | 4s | 0 |
| 11-20 23:02 | **1s** | 0 |
| 11-25 18:02 | **105s** | 1 |
| 11-27（4 次启动） | ~100s | 6 |

- 链路：`MetaConfiguration.setApplicationContext` → `MetaManager.parseDBMeta` → `DefaultMetaStore.load()` 5 条并行 `select *`（platform_dev_table/column/view/table_check/table_foreign），`allOf().join()` 阻塞 main。
- 泄漏堆栈定位慢查询：`load$1`（platform_dev_table，含 view_sql longtext）与 `load$3`（platform_dev_view，含 view_construct mediumtext + view_column json）各持连 60~100s；行数最多的 column 表不慢。
- 解析代码自 2026-08-14（7e5ac848）未变 ⇒ **11-20→11-25 之间数据侧/远端共享库劣化**，方向判定见同目录 SQL 脚本 B 段。

## 本轮改动（用户裁定：仅补观测，不改解析行为）

1. **计时日志**：`DefaultMetaStore.load` 五分支各记 `rows=/cost=ms` + 总耗时；`MetaManager.parseDBMeta` 结束记总耗时与五路行数。
2. **p6spy 盲区修复**（根因见下）：`FrameworkJdbcAutoConfiguration` 的 primary/secondary `JdbcTemplate` 创建时若 DataSource 未被容器装饰则按同一装饰器链补装饰（防双包：已是 `DecoratedDataSource` 则跳过）。

### p6spy 盲区根因

`BeanPostProcessorChecker` 日志实锤：`shiroConfiguration → dataSourceConfiguration → primaryDataSource → primaryJdbcTemplate → primaryDao`
在 **BeanPostProcessor 注册阶段**被 shiro 的 BPP 依赖链提前创建，早于 datasource-decorator 的 BPP 注册，
此后容器装饰不再作用于该链 ⇒ primary 池从未被 p6spy 装饰（11-20 即如此，非新问题）；
dynamicDataSource/dynamicDao 正常创建故被装饰（/log/sql 里只有 search 走 dynamicDao 的查询落盘）。
修复落点选 JdbcTemplate 创建处：无论 bean 是否被提前创建都保证装饰恰好一层。

## 验收（下次启动）

1. startup 日志出现 5 条 `meta-store-load [platform_dev_*] rows=…, cost=…ms` 与 `parse meta data in database done, …, cost=…ms`。
2. `/log/sql` 当日文件 grep `platform_dev_` ≥5 条带 `took` 记录。
3. 泄漏告警若仍出现，堆栈中 Hikari 与 DataSourceUtils 之间应出现 `com.p6spy` 帧。

## 下一轮选项（待 A 段测量数字定案）

- 大字段载荷 ⇒ 启动查询显式列清单裁剪 view_construct/view_sql + 查询期按需补装（custom/virtual 视图首次查询回填，仍空维持现有硬失败）。
- 垃圾行 ⇒ 执行 SQL 脚本 C 段清理。
- 服务端慢 ⇒ 共享库治理（锁/IO/负载），代码侧只能靠裁剪降低暴露面。
