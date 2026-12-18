# 异常类型自定义是否记录日志（isLogRequired 钩子）

## 设计

沿用 `CoreException` 既有的可覆写钩子模式（`getHttpStatus()`/`getDocSlug()`/`getUserMessage()`），新增第四个钩子：**是否记录服务端日志由异常类的定义者声明，处理器只遵守约定**。

### 1. `CoreException`（geelato-lang）新增钩子

```java
/**
 * 该类异常是否需要记录服务端错误日志并落库（platform_exception_log）。
 * 默认 true。属于常规业务事件、非服务端错误的异常（如鉴权不通过、令牌过期）
 * 由定义者覆写为 false：处理器将跳过 log.error 与异常落库，响应也不再附带反馈凭据。
 */
public boolean isLogRequired() {
    return true;
}
```

### 2. 鉴权类异常覆写为 false（5 个类，各加一个覆写方法）

| 类 | 码 | HTTP | 理由 |
|---|---|---|---|
| `UnauthorizedException`（web-common） | 20005 | 401 | 未授权访问，前端自动跳登录，常规事件 |
| `InvalidTokenException`（web-common） | 20002 | — | 令牌过期/校验失败，常规事件 |
| `AuthBadRequestException`（web-platform） | 20003 | 400 | 鉴权链路参数错误（如验证码错误） |
| `AccountOperationForbiddenException`（web-platform） | 20004 | 403 | 无权操作，用户行为问题非服务端错误 |
| `LoginMultiTenantException`（web-platform） | 20001 | — | 需选择租户，属常规登录流程（前端凭 20001 弹租户框），非错误 |

### 3. `PlatformExceptionHandler` 遵守约定

`coreException2PlatformErrorResult`：
- `isLogRequired()==true`（默认）：现有行为不变——`log.error(logTag=…)` + `recordExceptionLog` 落库 + 响应携带 logTag，msg 末尾追加"（错误码 x，反馈凭据 y）"
- `isLogRequired()==false`：跳过日志与落库，**不生成 logTag**（无日志可关联，凭据无意义），msg 返回纯 `getUserMessage()` 文案、不追加后缀；docUrl/HTTP 状态等其余行为不变

### 4. 文档

`error-codes.md`：20xxx 段说明鉴权类不记录服务端日志、无反馈凭据；"用户提示与反馈凭据"一节补充 `isLogRequired` 机制（新增异常类时由定义者决定）。

### 5. 测试

web-platform 新建 `PlatformExceptionHandlerTest`（mock 注入的 `ExceptionLogService`）：
- `UnauthorizedException` → HTTP 401、`record()` 零调用、msg 无"反馈凭据"、`data.logTag` 为 null
- 普通 `CoreException`（如 SQL 异常）→ `record()` 恰好一次、msg 含"错误码/反馈凭据"、logTag 非空
- 若模块无 mockito/starter-test 依赖则手写 `ExceptionLogService` 假实现

### 6. 验证

`mvn -pl geelato-lang,geelato-web-common,geelato-web-platform -am test` + 编译下游。

## 影响面

- 未覆写的所有异常类行为不变（默认 true）
- 兜底 `handleOtherException`（非 CoreException）不变，仍记录
- 收益：error 日志与 platform_exception_log 不再被扫描器/过期会话刷屏，真实故障的信噪比提高