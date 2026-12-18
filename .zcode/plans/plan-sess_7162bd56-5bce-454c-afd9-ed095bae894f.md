# 计划：p6spy SQL 日志能力随 geelato-orm 下沉，修复上层宿主 DSL 不打印最终 SQL

## 根因（已查明）

- p6spy 通过 `p6spy-spring-boot-starter:1.9.2`（gavlyukovskiy datasource-decorator）集成，机制是注册 `BeanPostProcessor` 装饰**所有 DataSource 类型的 Spring bean**（含 dynamicDataSource 路由器，装饰在路由器外层，DSL/dynamicDao/primary/动态池经路由的全部 SQL 均被记录）。
- 该依赖**全仓库只声明在 `geelato-web-quickstart/pom.xml:121-125`**。上层兄弟项目宿主 classpath 无此 jar → 自动配置不激活 → BPP 不注册 → 宿主里写的 `decorator.datasource.p6spy.*` 属性被静默忽略（无任何代码读取）。这就是"配了 p6spy 也不打印"的根因。
- 佐证：quickstart 本机 `D:\log\sql\` 存有 9-22~9-24 的多行格式 SQL 日志（含动态池 URL 的 SQL），quickstart 装饰链是通的；quickstart 依赖链不含 geelato-script/exception，用户测试宿主必在上层。

## 变更内容（3 个文件）

### 1. `geelato-orm/pom.xml` — 添加依赖
```xml
<dependency>
    <groupId>com.github.gavlyukovskiy</groupId>
    <artifactId>p6spy-spring-boot-starter</artifactId>
    <version>1.9.2</version>
</dependency>
```
compile scope、非 optional（必须传递，否则下沉失效）。所有依赖 geelato-orm 的宿主（上层应用、部署包、MCP）自动获得装饰能力。

### 2. `geelato-web-quickstart/pom.xml` — 移除 121-125 行的重复声明
依赖经 orm 传递仍在，行为不变。

### 3. orm 模块新增默认配置（关键，防行为漂移）
仅下沉依赖不够：p6spy 缺省 appender 是 stdout + 单行格式，不走 slf4j/logback，各宿主输出会与 quickstart 不一致。新增：

- `geelato-orm/src/main/java/cn/geelato/orm/config/P6SpyDefaultsEnvironmentPostProcessor.java`：向 Environment **addLast**（优先级最低，宿主显式配置可覆盖）注入默认值：
  ```
  decorator.datasource.p6spy.logging=slf4j
  decorator.datasource.p6spy.multiline=true
  decorator.datasource.p6spy.enable-logging=${GEELATO_SQL_LOG_ENABLED:true}
  ```
  保留 GEELATO_SQL_LOG_ENABLED 环境变量开关语义，默认开箱即打。
- `geelato-orm/src/main/resources/META-INF/spring.factories`：注册该 EnvironmentPostProcessor（Boot 3.0 该扩展点仍走 spring.factories；若文件已存在则追加）。
- 非 Boot 纯库使用场景不触发 EPP 与自动配置，零影响。

quickstart 的 `application.properties:39-41` 三行**保持不动**（显式值优先于 defaults，行为不变，注释保留作文档）。

## 验证

1. `mvn -pl geelato-orm -am compile`（Windows 下避免 clean，防 IDE 文件锁）+ `mvn -pl geelato-orm install`（上层宿主消费 SNAPSHOT）。
2. `mvn -pl geelato-web-quickstart dependency:tree -Dincludes=com.github.gavlyukovskiy` 确认传递解析正常。
3. orm 新增一个 EPP 单测：模拟 Environment，断言三个默认值注入且宿主显式配置可覆盖。
4. 用户侧端到端冒烟：上层宿主重启后执行一条 `MetaFactory.query(...).list()`，控制台应出现 `p6spy` logger 的多行 SQL（statement + 参数回填 + took 耗时）。

## 边界与后续（本次不做，已与用户确认）

- Registry 直取裸池路径（`PlatformDataSources.getDataSource(connectId)` 返回非 bean 的裸 HikariDataSource，绕过路由装饰）留待后续；DSL 主链路（dynamicDao→dynamicJdbcTemplate→装饰后 dynamicDataSource）不受影响。
- 部署包(pack)宿主 pom 模板、MCP 模块若依赖 orm 将默认开始打 SQL 日志（如需静默设 GEELATO_SQL_LOG_ENABLED=false），部署链路同步留后续确认。
- 宿主如需 SQL 日志落文件（${LOG_DIR}/sql/ 路由），参照 quickstart geelato-logback.xml 的 p6spy logger 段，各宿主 logback 自治。