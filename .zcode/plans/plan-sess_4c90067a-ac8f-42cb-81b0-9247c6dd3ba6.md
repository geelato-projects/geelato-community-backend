# 打印最终执行 SQL 的能力落地（激活 p6spy，配置级零侵入）

## 背景
工程已内置 `p6spy-spring-boot-starter:1.9.2`（geelato-web-quickstart/pom.xml:121-125），配置框架已就位但 `enable-logging=false` 未激活。p6spy 在 DataSource 装饰层拦截，能拿到**参数回填后的最终 SQL + 执行耗时**，覆盖全部 JDBC 流量（MQL / DSL / 实体 / 原生 SQL / SQL 脚本 / 存储过程 / 动态路由切库后的真实执行），且完全配置级实现，不自研插桩——否决了 AOP 挂 `cn.geelato.core.orm.Dao.*` 的方案（覆盖面不如 p6spy，native/call/脚本路径会漏，且违背"横切能力不自研插桩"原则）。

用户已确认：quickstart 中**默认开启**；JdbcTemplateQueryExecutor 的 3 处 System.out **直接删除**。

## 改动清单（3 个文件）

### 1. geelato-web-quickstart/src/main/resources/application.properties（37-40 行 p6spy 段）
- `decorator.datasource.p6spy.enable-logging=false` → `decorator.datasource.p6spy.enable-logging=${GEELATO_SQL_LOG_ENABLED:true}`
  - 默认开箱即用；需要静默时设 `GEELATO_SQL_LOG_ENABLED=false`，与 quickstart 现有开发态默认（es.debug、mql-playground）风格一致
- 残留标记注释 `#p6sy#` 替换为正式说明注释：能力说明（装饰所有 DataSource、slf4j 输出、logger 名 `p6spy`、multiline 格式、环境变量开关）
- `logging=slf4j`、`multiline=true`、`logging.level.p6spy=INFO`（51 行）保持不动

### 2. geelato-web-quickstart/src/main/resources/geelato-logback.xml
仿照 pack 模块路由样板（156-175 行）：
- 新增 `sqlLogFile` appender：`RollingFileAppender` + `SizeAndTimeBasedRollingPolicy`，路径 `${LOG_DIR}/sql/%d{yyyy-MM-dd}.%i.log`，maxFileSize=1000MB、maxHistory=2，pattern 用现有 `${LOG_PATTERN}`
- 新增 `<logger name="p6spy" additivity="false">` → 挂 `sqlLogFile` + `console`（插在 interceptor logger 之后、`<include>` 之前）
- 效果：SQL 日志控制台可见 + 独立目录 `/log/sql/`，不混入 runtimeLogFile

### 3. geelato-orm/src/main/java/cn/geelato/orm/executor/JdbcTemplateQueryExecutor.java
- 删除 3 处无条件 `System.out.println`（48 行"执行查询SQL"、64 行"执行统计SQL"、87 行"执行原生SQL"）——p6spy 已在 JDBC 层统一覆盖最终执行 SQL，保留即双路，符合"没用双路不保留"原则

## 明确不动的边界
- **geelato-web-runtime / geelato-web-designer**：不加 p6spy 依赖，生产部署天然不刷 SQL 日志（慢 SQL 诊断走已定稿的 OTel 方向，不冲突）
- **MetaBaseSqlProvider.java:96 已有 `logger.debug("final-sql: ...")`**：SQL 生成侧诊断日志已存在，不动；排查 SQL 生成问题时把 `cn.geelato.core.sql.provider` 调到 DEBUG 即可
- MCP 模块不在聚合构建，不在本次范围

## 验证
1. 编译：`mvn -f geelato-orm/pom.xml compile`（增量编译，不 clean，规避 Windows IDE 文件锁；需先 export Unix 风格 PATH 加 maven/jdk17）
2. 启动 quickstart，调用任意业务接口（如 meta/list 或登录），确认：
   - 控制台与 `${LOG_DIR}/sql/`（LOG_DIR 默认 /log）出现 p6spy multiline 日志：`took Xms | statement | ...` + 回填参数后的 SQL
   - 设 `GEELATO_SQL_LOG_ENABLED=false` 重启后无 SQL 日志输出
3. 若本地启动环境受限，退化为确认启动日志中 datasource-decorator 的 p6spy 装配记录