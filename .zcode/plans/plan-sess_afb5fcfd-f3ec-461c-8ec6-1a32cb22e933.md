# API Reference 章节：平台 srv 接口全量清单

## Context

文档站"📚 API 与参考手册"章节目前只有双轨模型说明页和一份指向另一仓库 GitHub 的过期链接清单（本地 `SrvExplain/` 目录已不存在），没有真正的接口文档。本次改造：章节更名为 **API Reference**，并把平台 `cn.geelato.web.platform.srv` 包下 **90 个 Controller、约 507 个端点**全量落成文档——单一章节，每个业务域（= srv 子包）一页，页内按 Controller 分节，每个端点一张密集表格（URL / 参数 / 返回）。中英同步生成。

已探明的关键事实（实现时直接复用，勿重查）：
- 侧边栏 label：`website/sidebars.ts:232`；英文翻译：`website/i18n/en/docusaurus-plugin-content-docs/current.json:70-72`
- Controller 注解体系：`@ApiRestController`（category=platform）/ `@DesignTimeApiRestController`（platform-design）/ `@ApiRuntimeRestController`（platform-runtime），定义于 `geelato-web-common/.../annotation/`
- **URL 前缀规则**（`geelato-web-quickstart/.../ApiPrefixAutoConfiguration.java`）：`@ApiRestController` 家族注解的 Controller 自动加 `/api` 前缀；**字面 `@Controller/@RestController` 不加**——`PackageController`（/package）、`SseController` 类推不在范围内，但 pack 域的 PackageController URL **无 /api 前缀**，须按实际写
- 公共参数逻辑在 `srv/ParameterOperator.java` + `srv/BaseController.java`（无公共端点）：分页别名 pageNum/current/page、pageSize/limit；GET 未传=-1 全量；POST body 未传默认 1/10；pageSize 钳制 [1,1000]；orderBy/order 别名，默认 `seq_no ASC,update_at DESC`；过滤键 `字段名|操作符`；请求头 appId/tenantCode 三级兜底
- 返回结构：`geelato-lang/.../api/ApiResult.java`（字段 msg/code/status/data/cache）+ `ApiPagedResult`（+total/page/size/meta/dataSize）/`ApiMultiPagedResult`/`ApiMetaResult`
- Controller 上无 Swagger/@Title 注解；描述只能从源码签名 + javadoc 提取，**严禁臆造参数**
- 构建约束：`onBrokenLinks: 'throw'`，双 locale 构建验证；新页交叉链接用相对 `.md`（中英双侧页面都存在，安全）

## 用户已定口径

1. 范围 = 仅 srv 包 90 个 Controller（不含 platform 非 srv 包 6 个、不含生态模块）
2. 每个业务域（srv 子包）一页，约 24 页，页内按 Controller 分节
3. 中英同步生成（约 24 页 × 2）

## 改动清单

### 1. 章节改名（2 处）
- `website/sidebars.ts:232`：`'📚 API 与参考手册'` → `'📚 API Reference'`
- `current.json:70`：`"📚 API & References"` → `"📚 API Reference"`

### 2. 删除过期页 srvexplain-catalog（中英 + 引用清理）
- 删 `official-docs/zh-cn/api/srvexplain-catalog.md` 和 en 镜像同路径文件
- sidebars.ts items 移除 `'api/srvexplain-catalog'`
- `api/reference.md` 内 2 处引用（L57、L69）、`help/glossary.md:161` 引用改为指向新的域页索引

### 3. 重写章节首页 `api/reference.md`（中英）
结构：
- 标题改为 `API Reference`（zh/en 均加 title+sidebar_label frontmatter）
- **公共约定**（核心增量）：`/api` 前缀规则（家族注解自动加、字面 @Controller 不加）；公共请求头 appId/tenantCode；分页参数（别名、GET -1 全量、pageSize 钳制 [1,1000]、pageNum<1 硬失败、默认排序）；过滤条件 `字段名|操作符` 语法；设计态/运行态分类说明（⚙ 设计态标注 = `@DesignTimeApiRestController`）
- **统一返回结构**：ApiResult / ApiPagedResult / ApiMultiPagedResult / ApiMetaResult 字段表
- **业务域索引**：24 行表格（域 | Controller 数 | 端点数 | 链接）
- 双轨模型叙事（OpenAPI/SrvExplain/MQL）精简保留一节

### 4. 新增 24 个业务域页（`api/srv/<包名>.md`，中英各 24 个文件）

包名字母序：ai, announcement, arco, auth, base, excel, file, gray, meta, model, mv, notification, ocr, ormhook, pack, platform, report, script, security, settings, site, tenant, weixin, zxing

每页结构：
```
---
title: API · 安全认证
sidebar_label: 安全认证
---
# 安全认证（security）

19 个 Controller，共 126 个端点。标注 ⚙ 的为设计态接口。

## UserController — `/security/user`

用户管理。

### list 用户分页查询

| 项 | 内容 |
| --- | --- |
| URL | `GET|POST /api/security/user/list` |
| 参数 | `withMeta`：query，boolean，默认 true；分页与过滤参数见[公共约定](../reference.md) |
| 返回 | `ApiPagedResult<?>`：`data` 当前页数据，`total` 总数 |
```

格式规则（所有域页统一）：
- Controller 节标题：`## <类名> — \`<基路径>\``，设计态加 `⚙`
- 端点节标题：`### <方法名> <中文语义>`（en 页用英文名+英文语义）
- **每端点恰一张表**，三行：URL / 参数 / 返回；多 verb 写 `GET|POST`；多路径并列写
- 参数必须逐一来自方法签名或 BaseController 公共逻辑，标位置（path/query/body/头）、类型、默认值；返回写 ApiResult 泛型与 data 实际内容（必要时读 Service 实现确认）
- PackageController 域页（pack）注意其 URL 无 `/api` 前缀

## 生成与校验流程

1. **分批子代理生成**（general-purpose 并行，约 8-10 批，按域分组：security 19 个一独立批、platform 13、base 15、model 7、ocr 6、script+report 6、excel+file+pack 8、meta+mv+auth+arco 6、其余微域合并一批）。每批任务提示内含：格式模板、URL 前缀规则、公共参数口径（不重读源码）、硬性要求（参数零臆造、设计态标注）。每批产出中英两份文件。
2. **完整性硬校验**（用户偏好 hard-fail）：脚本逐文件 `grep -c` 源码方法级 mapping 注解数 vs 对应域页端点节数，90 个 Controller 全部核对，差异清单非空则修复。
3. **构建验证**：`cd website && npm run build`（双 locale，onBrokenLinks throw）。按 memory 坑位甄别：挂死按命令行甄别 taskkill、clear 后二跑 ENOENT 属正常收敛、mermaid 语法错误构建不报错（本批无 mermaid）。
4. **渲染抽查**：build 后 serve 抽查 2-3 个域页表格渲染与锚点跳转。
5. 更新 memory：API Reference 章节定案口径（范围/组织/格式/URL 前缀规则）。

预计规模：24 域页 × 2 locale ≈ 48 个文件，约 507 张端点表 × 2。
