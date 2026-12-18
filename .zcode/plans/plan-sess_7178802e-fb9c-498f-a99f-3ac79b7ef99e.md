# MQL 归属表述修正：框架能力 → 平台能力

## Context

用户指出在线文档中 MQL 应属于**平台能力**而非**框架能力**，需要调整。

调查结论：
- **侧边栏与目录归属已正确**：`mql/overview`、`mql/usage` 已挂在 `website/sidebars.ts:113-115` 的 `🚀 Geelato Platform (平台)` 分类下，页面目录、交叉链接均无需移动。
- **归属错误只存在于正文表述**，且仅 1 处显式错误 + 3 处定位句偏差。全仓 30 个提及 MQL 的中文页面中，其余均为技术性或平台侧表述（orm/overview、script/kits、api/reference 等已正确写"平台"）。

## 改动清单

### 1. 显式归属错误（必改）

**`website/official-docs/zh-cn/authentication/overview.md`**
- :103 标题 `## 独立服务与框架能力的边界` → `## 独立服务与框架、平台能力的边界`（已 grep 确认无锚点引用，改动安全）
- :105 引言 `……与 Geelato 框架本身的边界建议如下：` → `……与 Geelato 框架及平台能力的边界建议如下：`
- :110 将一行拆为两条（沿用现有 `解决"……"的问题` 句式）：
  - `- **MQL（平台能力）**：解决"身份确认之后，前端与平台协议侧如何访问业务数据"的问题。`
  - `- **ORM（框架能力）**：解决"后端 Java 服务如何访问业务数据"的问题。`
  - 注意原行使用弯引号 `""`，Edit 时须精确匹配

**`website/i18n/en/docusaurus-plugin-content-docs/current/authentication/overview.md`**（英文镜像同步，仅同步对应节）
- :97 标题 → `## Boundary between Independent Service, Framework and Platform Capabilities`
- :99 引言 → `Recommended boundaries between the independent Auth Server and the Geelato framework and platform capabilities:`
- :104 拆为：
  - `- **MQL (Platform Capability)**: How the frontend and the platform protocol side access business data after identity is confirmed.`
  - `- **ORM (Framework Capability)**: How backend Java services access business data.`

### 2. 定位句主体写成 Framework（同步修正）

**`website/official-docs/zh-cn/mql/overview.md:8`**
- `……是 Geelato Framework 在平台侧提供的一套基于 JSON 的元数据查询与操作协议。` → `……是 Geelato 平台提供的一套基于 JSON 的元数据查询与操作协议。`（"在平台侧"随主体改为平台后自然消解，后文"平台通用数据接口"等表述已覆盖）

**`website/i18n/en/.../mql/overview.md:3`**
- `……used by Geelato Framework on the platform side.` → `……provided by the Geelato platform.`

**`website/i18n/en/.../mql/usage.md:3`**
- `how MQL is used in Geelato Framework for……` → 删去英文镜像自行添加的 `in Geelato Framework`，对齐中文源（中文源本就无 Framework 字样）：`This page explains how MQL is used on the platform side for query, save, delete, and expression-based data access.`

### 3. 相邻称谓（顺带对齐）

**`website/official-docs/zh-cn/guide/developer-navigation.md:8`**
- `提供框架能力矩阵、查询地图` → `提供能力矩阵、查询地图`（该矩阵含 MQL 等平台能力行；英文镜像本就写作 `capability matrix`，此处是与 en 对齐）

## 不改的部分（及理由）

- `website/sidebars.ts`：MQL 归属已正确，不动
- `metadata/overview.md:8`、`reference/core-modules.md:26`、`reference/metastore-extension.md:510` 等"框架基石/包含 MQL 引擎"字样：属实现层描述（代码确实在框架模块 geelato-core），非能力归属声明
- 附带观察（不在本次范围）：`platform-capabilities/global-context.md` 被挂在 sidebars.ts 框架能力 > 全局上下文 下，与目录命名相悖——如需调整可另行讨论

## 验证

1. `grep -rn "MQL / ORM" website/` 与 `grep -rn "Framework Capability" website/i18n/en/docusaurus-plugin-content-docs/current/mql/ website/i18n/en/.../authentication/` 确认无残留
2. `cd website && npm run build`——双 locale 构建通过，`onBrokenLinks: 'throw'` 保证拆行/改标题未破坏链接
3. 检查改动后各文件弯引号/标点风格与上下文一致