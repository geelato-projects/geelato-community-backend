# 删除在线文档「BOM 与 Starter」章节

## 范围界定
「BOM 与 Starter」= `reference/bom-and-starter.md`(中文主源 + 英文镜像各一份,侧边栏位于「🧠 架构与核心概念」分类末尾)。内容是概念性介绍(交付入口/覆盖范围/使用规则),无独有技术信息。

**保留不动**:`guide/app-scaffold-starter-project-guide.md`(脚手架接入实操指南)、各页中引入 `geelato-framework-bom` 依赖的接入步骤、`orm/datasource-extension.md` 的 Starter JDBC 默认值小节——这些是实际操作内容,不是该概念章节。`help/faq.md:21` 仅文字提及、无链接,不动。

## 改动清单

### 1. 删除章节文件(2 个)
- `website/official-docs/zh-cn/reference/bom-and-starter.md`
- `website/i18n/en/docusaurus-plugin-content-docs/current/reference/bom-and-starter.md`

### 2. 侧边栏条目
- `website/sidebars.ts:35` 删除 `'reference/bom-and-starter',` 一行

### 3. 清理交叉引用(7 处,删除链接所在行/小节)
中文:
- `official-docs/zh-cn/designer/platform-desginer.md:115` — 「推荐继续阅读」删该列表项
- `official-docs/zh-cn/runtime/platform-web-runtime.md:114` — 同上
- `official-docs/zh-cn/guide/minimal-integration.md:75` — 「下一步」删「理解交付入口:BOM 与 Starter」项
- `official-docs/zh-cn/help/glossary.md:149-153` — 删除 `### BOM / Starter` 小节(其上 `## 交付` 与其后 `### App Scaffold` 保留;英文无 glossary,无需同步)

英文镜像(同步删除,3 处):
- `i18n/en/.../designer/platform-desginer.md:111` — Suggested Reading 删该项
- `i18n/en/.../runtime/platform-web-runtime.md:109` — 同上
- `i18n/en/.../guide/minimal-integration.md:81` — 同上

### 4. 验证
- 在 `website/` 目录跑一次文档构建(`npm run build`),确认无死链报错(站点配置 `onBrokenLinks: 'throw'` 兜底)。
