# D7 日志降噪（先行执行，独立于其余 OTel 交付物）

三处改动，各自独立、可单独回退：

## 改动 1：final-sql 日志降级（geelato-core，1 行）
- `geelato-core/src/main/java/cn/geelato/core/sql/provider/MetaBaseSqlProvider.java:97`
- `logger.info("final-sql: {}", ...)` → `logger.debug(...)`
- 依据：全仓检索该日志仅此一处、无测试/文档依赖；它每次 SQL 生成必打（含子命令递归），是高频同步 IO。降为 debug 保留排障能力（显式调级别即可见）

## 改动 2：关闭 p6spy 全量 SQL 日志（geelato-web-quickstart 配置，1 行）
- `geelato-web-quickstart/src/main/resources/application.properties:47`
- `decorator.datasource.p6spy.enable-logging=true` → `false`
- 依据：与 final-sql 同为每条 SQL 的 INFO 双份记录；调试需要全量 SQL 时临时改回（保留 47-49 行其余 p6spy 配置与 59-60 行日志级别不动）

## 改动 3：出厂默认日志级别收紧（geelato-web-quickstart 配置，1 行）
- `geelato-web-quickstart/src/main/resources/application.properties:57`
- `logging.level.cn.geelato=debug` → `info`
- 依据：生产噪音大；仅改出厂默认，开发期可显式覆盖（-D 或环境变量 logging.level.cn.geelato=debug）

## 验证
- 增量编译：`mvn -pl geelato-core,geelato-web-quickstart -am compile`（Windows 避 clean 防 IDE 文件锁）
- 单测：`mvn -pl geelato-core test`（MetaBaseSqlProvider 所在模块，确认无依赖该日志输出的用例）
- 效果确认：三处 grep 复核改动落位；说明 p6spy 关闭后调试 SQL 的临时开启方式

## 不做
- 其余 D1~D6（OTel 接入）待后续另行批准执行；本步不引入任何 OTel 相关改动