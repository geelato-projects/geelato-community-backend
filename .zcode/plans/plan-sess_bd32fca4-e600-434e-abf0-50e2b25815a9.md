# geelato-script 执行链路日志:入参 / kit 调用 / 结果一览无遗

## 现状结论
geelato-script 主源码**零日志**:所有可观测数据(costMs、rowCount、trace、console、execId)只塞进内存 `ScriptResult` 随调用返回,异常也不打日志。slf4j-api 已由 parent pom 全局继承,fastjson2(2.0.40)同样全局可用且模块主码已在用——**无新依赖**。

## 日志设计(以 execId 串联一次执行的全部行)

```
SCRIPT-START exec=a1b2.. lang=js profile=exception-judge version=geelato/v1 name=ORDER_TIMEOUT dryRun=true timeout=5000 tenant=xxx user=xxx
SCRIPT-BODY  exec=a1b2.. len=251 :: function judge($gl){ ...
SCRIPT-PARAM exec=a1b2.. params={"a":1} bindings={"$ctx":{...}}
KIT          exec=a1b2.. sql.query rows=3 cost=12ms :: SELECT id,name FROM t WHERE ...
KIT          exec=a1b2.. http.post cost=230ms :: POST https://host/x -> 200
KIT-DRYRB    exec=a1b2.. sql.update dry-run 已回滚 affected=2
SCRIPT-DONE  exec=a1b2.. status=SUCCESS cost=45ms rows=3 trace=2 console=0 value={"hits":2}
SCRIPT-FAIL  exec=a1b2.. status=ERROR code=RUNTIME line=12 cost=45ms msg=xxx (+脚本 polyglot 堆栈)
CONSOLE      exec=a1b2.. [warn] ...            ← 仅失败时附最近 ≤10 条 console
```

## 改动清单

**geelato-script 模块(核心)**
1. `core/DefaultScriptEngine.java` — `@Slf4j`;execute() 组装 kitCtx 后打 START/BODY/PARAM 三行;成功/TIMEOUT/ERROR 三个出口统一打 DONE/FAIL 行(FAIL=ERROR 级别,附 `ScriptError.stack` 与 console 尾部);新增私有静态格式化方法:fastjson2 序列化 + 失败 fallback `String.valueOf` + 截断(脚本内容/params/bindings/value 均 2000 字符,超长标注总长)
2. `kit/KitContext.java` — `record()` 内打一行 KIT 日志(`execId/ns/method/rows/costMs/summary`)。单点覆盖全部六个内置 kit + 消费方自定义 scoped kit(execId 字段已存在)
3. `core/ScriptExecution.java` — 新增可选 `scriptName` 字段(日志定位用)
4. `kit/builtin/SqlKit.java` / `MqlKit.java` — dry-run 写通道回滚处打 `KIT-DRYRB` 行(affected 提升到局部变量以便 finally 打印)
5. `kit/builtin/EncryptKit.java` — md5/aes/aesDecrypt 补 TraceEntry(让 KIT 日志覆盖加密调用;ctx/parameter 纯读取不加,避免噪音)
6. `rest/ScriptExecuteRequest.java` + `ScriptExecuteController.java` — 透传可选 scriptName

**消费方(补脚本定位标识)**
7. `geelato-exception` PipelineEngine — `.scriptName(规则 code)`
8. `geelato-alert` AlertTemplateService — `.scriptName(模板 code + ":title"/":content")`

**日志路由(照 pack 先例)**
9. `geelato-web-quickstart/src/main/resources/geelato-logback.xml` + `geelato-logback-es.xml` + `geelato-web-runtime/src/main/resources/logback-spring.xml` — 新增 `scriptLogFile`(RollingFileAppender,`${LOG_DIR}/script/%d{yyyy-MM-dd}.%i.log`,1000MB/2天) + `<logger name="cn.geelato.script" additivity="false">` 双写 console

## 关键决策
- **不加开关**:必然行为,要静默调 logback logger 级别即可(用户既定偏好)
- 不用 MDC(脚本在 worker 池线程执行,主线程设 MDC 无效),全部手动拼 execId
- bindings 值可能含宿主对象:序列化 try-catch fallback,失败退化为打印 key 集合
- 注释从简(用户偏好)

## 测试与验证
- 新增日志断言测试(logback ListAppender):START/PARAM/DONE 行存在、execId 一致、截断生效、FAIL 含 code/line 与 console 尾部
- SqlKitTest 补 dry-run 回滚日志断言
- 回归:geelato-script 全模块 `mvn test`(Git Bash 需先 export Unix 风格 PATH;遇上游 SNAPSHOT 过期加 `-am`);exception/alert 模块编译验证
- 现有 15 个测试类不受影响(builder 加字段向后兼容)