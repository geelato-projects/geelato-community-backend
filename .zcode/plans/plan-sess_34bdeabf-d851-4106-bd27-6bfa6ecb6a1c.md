# 站内信重要程度级别区分能力(四级制 + 按级别排序)

## 现状结论

`platform_notification` 表**已有 `priority` 列**(tinyint,默认 0),发送链路(`NotifyRequest.priority` → `NotificationService.dispatch` → 落库)已透传,收件箱查询也已带出该字段——但它是**裸 int**:无级别定义、无值域校验(任意整数都能写入)、查询不支持按级别过滤/排序、SSE 实时推送顶层不带级别、文档速查表也未收录。本次工作是把该字段**语义化为重要级别**并补齐消费端能力,零 DDL 变更。

## 关键决策

1. **复用 `priority` 列,不新增列**——存量数据默认 0 自动落"普通"级,tinyint 可支撑四级。
2. **四级制**:0=普通(normal)、1=提醒(remind)、2=重要(important)、3=紧急(urgent)。
3. **发送端硬校验**:非法值抛 `IllegalArgumentException` 并列明合法值域(含 geelato-message 等外部调用方都会得到明确报错,不做静默钳制)。
4. **查询过滤用 `priorityGe`(≥某级)**:"重要及以上"= `priorityGe=2`,"只看紧急"= `priorityGe=3`;不做精确匹配参数,避免冗余。
5. **排序**:pageQuery 增加可选参数 `orderByPriority=true`,按 **priority desc(级别从高到低)+ createAt desc(同级别内时间倒序)**;不传时默认仍 createAt desc(不改变现有行为)。不开放任意客户端 orderBy——排序字段白名单受控,维持现有"防注入"原则。
6. 按级别排序不影响未读数(计数无排序语义)。

## 改动清单

### 1. 新增枚举 NotificationPriorityEnum
`geelato-web-platform/src/main/java/cn/geelato/web/platform/srv/notification/enums/NotificationPriorityEnum.java`

- `NORMAL("普通", 0)` / `REMIND("提醒", 1)` / `IMPORTANT("重要", 2)` / `URGENT("紧急", 3)`
- `value()` / `label()`,静态 `of(int)`(非法值抛异常,信息含完整值域)、`isValid(int)`
- 风格参照 core 的 `EnableStatusEnum`(int value + String label)

### 2. 发送端校验
`NotificationService.validate()` 增加 priority 合法性检查(调用枚举校验)。`buildNotification` 透传逻辑不变。

### 3. 注释与 DDL 说明更新
- `NotifyRequest.priority` 注释 → "重要级别:0普通(默认)/1提醒/2重要/3紧急,非法值拒绝"
- `Notification.priority` 的 `@Title` 补 description 值域说明
- `geelato-app-scaffold-starter/init/platform_notification.sql` priority 列注释 → `'重要级别:0普通 1提醒 2重要 3紧急'`(仅影响新库初始化;存量库列已存在,注释非功能性,无需迁移)

### 4. 收件箱按级别过滤 + 排序
- `NotificationUserService.pageQueryInbox` 增加 `Integer priorityGe` 与 `boolean orderByPriority` 参数:
  - 过滤:与 bizType 同模式——`querySubjectIds(Filter.ge("priority", v), Filter.eq("delStatus",0))` 预查主体 id 再 `Filter.in` 过滤(空结果提前返回空页)
  - 排序:orderByPriority=true 时 ORDER BY n.priority DESC, n.create_at DESC;否则维持现状 createAt desc
  - 注意:priority/createAt 属 JOIN 主体表(n)字段,收件人状态表(nu)无 priority 列——实现时验证 MetaFactory DSL 的 `Order` 对 JOIN 查询能否解析到主体表列;若不能,用 DSL 的 raw 表达式排序(与现有 `.raw("n.del_status = 0")` 同类手段)
- `countUnread` 增加带 `priorityGe` 的重载(同模式),支撑"重要及以上未读数"角标
- `NotificationController.pageQuery` 解析 body 中 `priorityGe`、`orderByPriority`;`/unread-count` 增加可选 query 参数,不传=全部(行为不变)

### 5. SSE 推送负载
`InAppChannel.toPushPayload` 顶层补 `priority`(int)与 `priorityLabel`(中文标签,前端免维护映射)。

### 6. 单元测试
`geelato-web-platform/src/test/.../srv/notification/enums/NotificationPriorityEnumTest.java`(纯 JUnit,模块已有同类传统):of 合法/非法值、isValid、label;非法值断言异常信息含值域说明。

### 7. 文档
`docs/notification/integration-guide.md`(该文件已有未提交修改,只动相关小节):
- 2.1 NotifyRequest 字段速查表补 priority 行(当前缺失)
- 2.2 补 pageQuery 的 `priorityGe` / `orderByPriority` 参数说明、unread-count 的 `priorityGe`、SSE 负载新字段
- 顺带:`docs/notification-test.sh` / `.ps1` 发送示例补 priority 字段(若有发送示例)

## 不做的事

- 不改变默认排序(默认仍时间倒序,`orderByPriority=true` 时按级别从高到低;如需默认即按级别排请说明)
- 不开放任意客户端 orderBy(维持白名单受控,防注入原则不变)
- 不加精确匹配单级参数(`priorityGe` 已覆盖)
- 不接字典表(四级固定枚举;必然行为不加配置开关)

## 验证

- `mvn compile` + 运行新单测(geelato-web-platform 模块)
- 硬校验行为:发送 `priority=5` 应返回明确错误信息列出合法值域
- 排序 SQL 正确性:验证 orderByPriority 生成的 SQL 为 `ORDER BY n.priority DESC, n.create_at DESC`