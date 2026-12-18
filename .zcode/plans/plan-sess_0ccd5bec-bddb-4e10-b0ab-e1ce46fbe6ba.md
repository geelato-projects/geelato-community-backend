# geelato-script 在线文档章节规划

## 目标

在文档站（`website/`，Docusaurus，中文主源 `official-docs/zh-cn/`）中把现有"脚本引擎"章节扩充为完整的 geelato-script 独立章节，共 7 页，与需求的 6 点一一对应。

## 章节结构（7 页）

现有 `script/overview.md`（概览）与 `usage.md`（编写手册）保留为基底，变量表与 kit API 详表迁移到新页；新增 4 页。

| 文件 | 对应需求 | 内容要点 |
|---|---|---|
| `script/overview.md`（微调） | — | 定位/执行模型/沙箱约束/版本与档案/宿主装配；更新"推荐阅读"指向新页 |
| `script/usage.md`（重构） | 需求1 | 脚本结构；**执行脚本**：SDK 入口（`ScriptEngine.execute` + `ScriptExecution` 参数表、`parseOnly` 语法预检）与 REST 端点（`POST /api/script/execute`、`/api/script/parse`、`catalog`、`versions`，`geelato.script.rest.enabled` 开关、仅限内网）；**指定引擎版本**：缺省 `v1`、`execution.engineVersion`、未知版本硬失败、DEPRECATED 警告/RETIRED 拒绝、EngineAdmin 版本管理端点；保留写通道 dry-run、错误处理、最佳实践 |
| `script/context.md`（新建） | 需求2 | 内置上下文详解：`console`（5 个方法、单条截断 2000/上限 100 条、恒可见）、`$env`（execId/lang/engineVersion/profileId/startedAt/timeoutMs/tenant*/app*/user*/attrs 键清单，只读）、`$ctx`（业务上下文，与 `$gl.ctx` 同源）、`$params`（与 `$gl.parameter` 同源）、`$input`（管道上一步输出）；白名单规则（`ScriptProfile.variables` 过滤、`console`/`$env` 恒可见、kit 形态受 `namespaces` 约束而非变量白名单） |
| `script/kits.md`（新建，自 usage.md 迁移扩充） | 需求3 | 六件套 API 详表+完整示例：`$gl.sql`（含跨库三段路由/跨实例写拒绝）、`$gl.mql`（方法对齐 /meta/*、explain）、`$gl.http`（三重管控）、`$gl.encrypt`、`$gl.ctx`、`$gl.parameter`；`$gl.help()` 速查；KitDtsGenerator 生成 TS 声明供 IDE 提示 |
| `script/custom-kit.md`（新建） | 需求4 | 自定义 Kit 开发：`@GraalService`/`@GraalFunction` 注解模型、参数/返回类型 interop 白名单（违规启动 fail-fast）、单例 vs scoped（`(KitContext)` 构造器判定）、三种注册通道（`scan-packages` 配置扫描 / `registerKit` 编程注册 / `ScriptEngineCustomizer` Bean）、`ScopedKitFactory`、build() 默认注册与同名覆盖、`RevisionDeriver` 把定制 kit 固化到版本快照；以 `kit/demo/DemoService.java` 为模板示例 |
| `script/host-library.md`（新建） | 需求5 | 第三方库引入：脚本侧类访问白名单（`Java.type` 仅限少数 JDK 类，不能 import 任意类）；宿主声明通道：编程 `hostPackage(alias, pkg)` + `hostExcludes`、声明式 `META-INF/gl/script-kits.properties`（`别名=包名`、`exclude=` 键、多 jar 合并）；挂载形态 `$kit.{别名}.{类名小写}.{方法}`；暴露规则（静态方法直接暴露、实例方法须 public 无参构造）、危险类拒绝清单（System/Runtime/Class/ClassLoader/Thread）、类名冲突/空库 fail-fast |
| `script/debugging.md`（新建） | 需求6 | 页首标注**"实验性功能，界面与体验待完善，接口可能调整"**；按已实现行为写：debug 会话模型（WAITING/RUNNING/EXITED/STOPPED）、REST 端点（`POST /api/script/debug/start`、`/api/script/debug/stop/{sessionId}`、`GET /api/script/debug/{sessionId}/status`）、CDP inspector（chrome://inspect 配置 ws 地址、连上前挂起、源码 `gl-debug://<scriptName>` 行号 1:1）、调试模式 dry-run 恒生效（副作用与线上一致）、playground 调试台（`/script-playground.html`） |

## 配套修改

1. **`website/sidebars.ts`**：`脚本引擎` category（第 62-65 行）items 从 2 项扩为 7 项，顺序：overview → usage → context → kits → custom-kit → host-library → debugging。
2. **英文侧边栏 label 翻译**：`website/i18n/en/docusaurus-plugin-content-docs/current.json` 补"脚本引擎"分类 label 翻译（修复现存缺口：英文站目前会显示中文 label），如有其他新增 label 一并补。
3. **英文镜像页面不新建**：遵循既有滞后策略（新页回退显示中文，不主动整页补译）；`en/script/overview.md`、`en/usage.md` 保持不动。

## 写作规范（沿用站内惯例）

- frontmatter 仅 `title` + `sidebar_label`；正文 H2/H3；脚本示例 ```` ```javascript ````、Java 示例 ```` ```java ````、配置 ```` ```properties ````
- 站内链接用 `(/docs/script/xxx)` 绝对路径风格（与现有 script 文档一致）；`onBrokenLinks: 'throw'`，所有链接必须可解析

## 实施步骤

1. **事实核对**：写每节前读对应源码确认细节，重点核对（探索报告与现有 usage.md 存在两处矛盾/未验证点）：
   - `dao.write-enabled` 缺省值（现有 usage.md 写"缺省 false"，探索报告称"缺省 true"，以 `ScriptEngineProperties.Dao` 源码为准）
   - REST 请求字段与端点路径（`ScriptExecuteController`、`ScriptDebugController`、`ScriptCatalogController`）
   - `$env` 键名清单（`DefaultScriptEngine.buildEnv`）、debug 会话字段（`DebugSession`/`DebugStatus`）
   - `DemoService` 模板实际代码、`HostKitDescriptors` properties 格式、`KitRegistry.scanHostPackages` 暴露规则
2. 依次写 7 页（新建 5 页 + 更新 2 页）。
3. 更新 `sidebars.ts` 与 en `current.json`。
4. 视情况微调 `guide/developer-navigation.md` 中指向 script 的链接（仅当需要指向新页时）。
5. **构建验证**：`website/` 下 `npm run build`（双 locale、死链 throw、sidebar 引用校验）。

## 不做的事

- 不改任何 Java 源码（纯文档任务）
- 不为 7 个页面补英文整页翻译
- 不重构英文镜像现有 2 篇旧文档