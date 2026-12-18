# 在线文档口语化治理：全局专业化改写

## Context

用户要求对在线文档站全局扫描，减少口语化描述，统一为专业工程文风。

扫描结论（已核实）：文档整体**已高度专业**（"如何"93 处 vs "怎么"8 处、"即可"34 处 vs "就可以"3 处），口语残留集中在有限模式、约 50 个文件：

| 模式 | 数量 | 分布 |
|---|---|---|
| 第二人称"你" | 65 | 近 7 成集中在 4 个文件：reference/spi-query-filter-and-save-fill-extension.md(14)、orm/datasource-extension.md(13)、reference/metastore-extension.md(9)、reference/security-provider-extension.md(8) |
| "拿到" | 23 | 散布（拿到 token/拿到实体等） |
| FAQ 标题"怎么办/怎么用" | 8 | authentication FAQ 标题、orm/overview.md 小节标题 |
| "跑通" | 5 | guide/minimal-integration.md 标题等 |
| "坑" | 3 | help/faq.md 标题、datasource-extension.md 等 |
| "您"(与"你"混用) | 7 | 散布 |
| 零散：其实/一堆/就可以/东西/我们把 | ~10 | 各 1-3 处 |
| emoji：👉(表格链接引导)×3、⚠️×1 | 2 行 | authentication/overview.md:28、script/debugging.md:8 |

英文镜像（website/i18n/en/.../current/，81 md）另余约 20 处非正式表达（you can/simply/just/for easy）。

**改写目标文风基准**（全模式零命中的现有规范页）：`reference/startup-process.md`、`exception/usage.md` —— 客观陈述、无第二人称、条件枚举化。

## 改写规则

- 你/您 → 去人称：条件句"若…时"或无主语祈使句；全文统一不出现"您"
- 拿到 → 获取/读取（按语义）
- 怎么办 → 如何处理；怎么用 → 如何使用
- 跑通 → 验证通过 / 完成最小可运行验证
- 最容易踩的坑 / 什么坑 → 常见陷阱 / 高频误用点
- 其实 → 删除（可删则删）；一堆 → 多项/大量；就可以 → 即可；东西 → 内容/组件（按语义）
- 我们把/我们看到 → 客观陈述（"框架将…"/"系统将…"）
- 👉 删除（保留纯文本链接）；⚠️ 删符号保留加粗提示文字

## 明确不动（白名单）

- 代码块内功能性内容：guide/developer-navigation.md:58 的 AI System Prompt（"你现在是一个…"）、JSON 占位符"你的主键ID"、消息示例"你好，这是一条测试消息"
- 专业术语：兜底/硬失败/降级/幂等/回滚/短路/穿透；"哈希链"（"哈"为误报）；"报错"（工程通用，18 处保留）
- 文件名、frontmatter、sidebars.ts、目录结构一律不动（onBrokenLinks:'throw'，不改结构即无构建风险）
- 根目录 docs/（开发笔记，不属站点）不动
- 英文镜像缺失页不补译（遵循既有规则：存在对应页才同步）

## 执行步骤

1. **zh-cn 主源全量治理**（website/official-docs/zh-cn/，约 50 个命中文件）：
   - 先重点句式重写上述 4 个高密度文件（"你"合计 44 处，需逐句改写而非机械替换）
   - 其余文件机械替换 + 局部句式微调，按目录分批推进，每批 grep 复查
2. **en 镜像同步**（website/i18n/en/docusaurus-plugin-content-docs/current/）：
   - 仅当对应中文页本次有改动且英文页存在时，同步改写对应句子
   - 另清理约 20 处 you can/simply/just 等非正式表达（改为正式陈述）
3. **执行前重扫**：扫描期间文件数仍在增长（88→96，文档在活跃维护），动手前先重新 glob 确认当前文件清单，避免基于过期快照

## 验证

- 全模式 grep 复扫（你/您/拿到/怎么办/怎么用/跑通/坑/其实/一堆/就可以/👉，排除白名单）归零
- `website/` 下 `npm run build` 双 locale 构建通过（zh-cn + en）