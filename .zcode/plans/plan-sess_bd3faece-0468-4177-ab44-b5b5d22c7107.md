## 修复方案:消灭单例 Controller 上的 request/response 共享字段覆写

### 改动 1:geelato-web-platform `srv/BaseController.java`(根因修复)
- 删除 `@ModelAttribute setReqAndRes` 方法(L70-74,已确认全仓库无子类覆写或直接调用)。
- 保留现有 `@Autowired setHttpServletRequest`(L47-50)——Spring 注入的是线程安全代理,按线程路由到当前请求,恢复 5b35fe5e 之前的安全语义。
- `response` 字段(L39)新增 `@Autowired setHttpServletResponse(HttpServletResponse)` 代理注入,替代原 @ModelAttribute 写入(顺带修掉 7 月起就存在的 response 同款竞态)。

### 改动 2:`PackageController.java`(同款拷贝)
- 删除自有 `request`/`response` 字段与 `@ModelAttribute setReqAndRes`(L87-93),改为 @Autowired 代理注入(与改动 1 同款);类内使用点逐一核对。

### 改动 3:geelato-web-common `controller/BaseController.java`(同款拷贝)
- 同样删除 @ModelAttribute 覆写、改 @Autowired 代理注入。该类当前在仓库内无子类,但作为对外发布的公共构件(MCP/mail 等兄弟工程可能继承),必须一并修。

### 不改的部分(明确说明)
- `RequestOperator.request`、`ParameterOperator` 各读取点(L38/60/78/91)代码不动——字段语义不变,只是持有者从"裸对象"变回"线程安全代理"。
- NotifyEvent.java:28 是每实例事件 POJO,非问题,不动。

### 验证
1. grep 确认仓库内不再有 `@ModelAttribute setReqAndRes` 及 `this.request = request` 残留(注意 web-common 无空格写法 `this.request=request`)。
2. 增量编译受影响模块(geelato-web-common、geelato-web-platform;Windows 下不做 clean,避免 IDE 文件锁;若 ECJ 坏字节码再 clean)。
3. quickstart 启动后并发验证:两个不同实体(如 il_eco / il_company)的 list 请求用并发 curl 循环打,校验每个响应的 data 与请求实体一致、无串号。

### 顺带报告、本次不动的既有隐患(独立于本 bug,建议另立任务)
- `DefaultSecurityInterceptor.afterCompletion` 未调 `SecurityContext.clear()`(线程复用残留租户/用户身份,影响缓存 key 与 ACL)。
- `DynamicDataSourceHolder` 多处 set 后无 finally 清理(PageController L117/196/218/242、FnService L235、RuleService L349/392 等)。
- `Dao.defaultFilterGroup` 单例可变字段设后不复位;`MetaBaseSqlProvider.tableAlias` 普通 HashMap + `EntityMeta.setTableAlias` 运行期写共享元数据(并发首查别名错乱);BaseController 三个共享 SimpleDateFormat。