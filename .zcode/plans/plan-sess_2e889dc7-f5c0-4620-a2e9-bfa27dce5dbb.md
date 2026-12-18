# 异常查阅章节（在线文档）

## Context

用户要求扫描平台全部自定义异常，并在在线文档新增"异常查阅"章节，列出**异常编码、什么错误、如何解决**。

探索结论：
- 平台异常体系 = `CoreException`（geelato-lang）基类 + 各模块子类，错误码以 `ERROR_CODE` 常量内聚，分段 10xxx/20xxx/30xxx/40xxx/50xxx/60xxx/70xxx。
- **码表页已存在**：`website/official-docs/zh-cn/reference/error-codes.md`（自称"唯一对照表"），但①各段码表**没有"触发原因/解决方法"列**（用户核心诉求）；②漏 10007（ViewTemplateParamException）、10028（SqlUnexpectedException）；③分段规则表漏 70xxx 行；④20005/10003 文案与源码漂移；⑤**未进侧边栏**，导航不可见。
- **运行时契约**：`ErrorDocResolver` 生成 `/docs/reference/error-codes#{code}` 锚点与 `/docs/reference/error-codes/{slug}` 详情页地址 → 码表必须**原页扩充**，不得迁移 URL。
- 英文镜像无此页 → 按既往定案只做中文，不整页补译。
- exception/ 章节（业务异常规则引擎）与本页（Java 异常类/错误码）是两回事，需文字区分。

**用户已确认归属**：挂在 📖 帮助中心分类内。

## 改动内容

### 1. 扩充 `website/official-docs/zh-cn/reference/error-codes.md`（核心）

- 各段码表增加**"常见原因 / 解决方法"列**（10xxx、1002x、20xxx、30xxx、40xxx、50xxx、60xxx、70xxx 全部段落），文案与解决方向取自扫描结论（如 10021 连接中断→稍后重试/查池配置；10023 唯一键冲突→改数据或查重复来源；20015 限流→稍后再试；60002 列不一致→按硬失败提示对齐实体与物理表等）。
- 补登缺失码：**10007**（`@pf` 参数仅 virtual 视图）、**10028**（SQL 未分类兜底）。
- 修正漂移（以源码为准，动手前先读源文件确认原文）：20005 `UnauthorizedException`、10003 `InvalidFilterFieldException` 的默认文案。
- 分段规则表补 70xxx 行。
- 新增**"体系外异常"附表**（用户要求覆盖所有自定义异常）：40903 `MailAccessException`、`McpException`、`ScriptExecutionException`、`DeliverException`、`IdeOptimisticLockException`（无码/特殊码，各自的处理方式说明）；同步微调"治理规则/已知限制"中"体系外暂不纳入"的表述为"以附表形式登记"。
- 页首加"如何查阅"小节：按码段定位大类、凭 docUrl 直达锚点、凭 logTag 走 `GET /api/exceptionLog/byTag/{logTag}` 排障（指向 help/troubleshooting 已有流程，不重复展开）。
- 页首加与"业务异常规则引擎"（exception/ 章节）的一句话区分。**跨章节链接一律用 slug 式绝对链接**（该页在英文站是回退页，相对 `.md` 链接必断链——既有 line 74 即此写法），若链接目标导致英文构建断链则退化为纯文字提及。

### 2. `website/sidebars.ts` — 帮助中心分类内新增子分类

```ts
{
  type: 'category',
  label: '异常查阅',
  items: [
    'reference/error-codes',
    'reference/error-codes/sql-execute',
  ],
},
```

放入"帮助中心"分类（help/* 旁）。英文侧 current.json 不加翻译 key（与"业务异常"分类先例一致，回退显示中文）。动手前先读 sidebars.ts 确认帮助中心节点实际写法。

### 3. 不改动

- `reference/error-codes/sql-execute.md`（已存在的 10002 详情页，保持原样，仅作为章节第二项挂入侧边栏）。
- 英文镜像（无对应页，不补译）；源码异常类文案（本次只改文档对齐源码，不改代码）。

## 实施步骤

1. **源码复核**：grep 全量 `ERROR_CODE`/异常类确认无遗漏；读 `UnauthorizedException.java`、`InvalidFilterFieldException.java`、`ViewTemplateParamException.java`、`SqlUnexpectedException.java` 确认文案原文；读 `website/sidebars.ts` 帮助中心节点。
2. 扩充 error-codes.md（按上述 8 点）。
3. 改 sidebars.ts。
4. **验证**：`website/` 下 `npm run build`（双 locale）。若出现回退页断链/ENOENT，按既往经验处理：改 slug 式链接、必要时 `docusaurus clear` 后连跑两次收敛。构建通过即锚点/链接/侧边栏均生效。

## 验收标准

- 帮助中心下可见"异常查阅"分类，含两页，中英文构建均通过。
- 全部 7 个码段 + 体系外附表均有"编码 | 异常类 | 什么错误 | 如何解决"完整信息；10007/10028 已登记；20005/10003 与源码一致。
- 页面标题锚点检查通过（既有锚点检查流程）。