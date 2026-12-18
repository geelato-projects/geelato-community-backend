# 元数据章节抽象化改写:剥离平台存储与接口层

## Context

用户反馈:元数据章节是**框架层**文档,不应出现具体存储表(platform_dev_*)。正确口径:**元数据是结构化数据的映射,不绑定固定数据库表,背后可以是 MySQL、Excel、MongoDB 等任何介质**;元数据定义自身的存储同样是 SPI 抽象。经确认:(1) /api/meta 端点、SimpleFieldMeta 前端契约、设计器触发等平台层操作接口内容**全部抽象化**;(2) 六表细节删除后在「平台实体」章节留一句指引。盘点结果:12 个文件中 10 个含待改内容(约 26 区块),zh/en 行号逐行对齐,可同步双改;文件当前无并行会话改动(git 工作区干净)。

## 改写口径(全局)

- 抽象叙事两处落点:①元数据**描述**的结构化数据,物理载体不限(MySQL 表/Excel/MongoDB 集合等);②元数据**定义自身**的存储由 MetaStore SPI 抽象,介质不限
- "DB 在线源/DB 源" → "在线定义源";代码标识符(`entityMetadataMapFromDatabase`/`parseDBMeta`/`refreshDBMeta`/`MetaDaoSql` 等)如实保留
- 删除所有 `platform_dev_*` 表名、@Col 物理列名列、@Entity 可持久化声明句、DDL 路径、"元数据的定义本身也是实体"辩证段
- 模型属性表**保留**(属性名/类型/默认值/含义),只去掉存储映射列

## 文件改动

### 1. 删除 interfaces.md(zh+en)
- 该页六表、/api/meta 端点、SimpleFieldMeta 契约、运维观测全部属平台层;剩余价值(MetaStore SPI 契约、脚本通道)并入 loading.md 与 extensions.md
- 删除前 grep `metadata/interfaces` 全站,清理所有引用(sidebars.ts、overview 导航、model/operations/extensions 延伸阅读,zh+en)
- **章节 6 页 → 5 页**:sidebars.ts 元数据分类 7 项 → 6 项

### 2. overview.md(zh+en)
- 开篇段植入核心口径句(结构化数据映射/介质不限)
- L8 "映射到哪张表" → "落在哪个数据源"
- mermaid: "DB 在线源 platform_dev_* 六表(设计器维护)" → "在线定义源(设计态维护,介质由 MetaStore 实现决定)"
- 双源模型表 DB 行 → "经 MetaStore SPI 读取设计态维护的定义"
- **"元数据落在哪里"整节替换**为"元数据定义从哪里来":SPI 抽象叙事 + 一句指引(平台默认实现的设计态存储与平台实体目录见 [平台实体](../entities/overview.md))
- 导航表去掉 interfaces 行(5 页 + metastore-extension)

### 3. model.md(zh+en,改动最重)
- mermaid 去掉基类链节点;6 句 `@Entity(name="platform_dev_*")` 持久化声明 → 各一句承载物描述
- 7 处属性表处理:ColumnMeta/TableMeta/TableForeign/TableView 删除"对应列名/列名"列;ConnectMeta 删除"约束"列(not null/255);TableCheck 行内括号列名剥除;charMaxLength 行删除 `character_maxinum_length` 拼写说明
- 基类链章节(L172 起)压缩为 2-3 句:定义类继承 IdEntity→BaseEntity→BaseSortableEntity(主键/审计字段/seqNo)是定义类自身的实现基座,业务实体的公共字段见 ORM 文档;锚链接同步更新
- EntityMeta 表 entityName 行、versionControl 行(TableMeta L168 整段)去掉表/列名,保留"乐观锁暂缓启用、SQL 生成未消费"事实
- L140 "(Map)构造器直接从 platform_dev_column 行装载" → "从 MetaStore 装载的定义数据构造";L150 connectId → "数据源连接标识,指向连接定义(ConnectMeta)"
- schema 反射节保留,加一句"当前适配 MySQL information_schema/SHOW INDEX"(与介质不限叙事一致且如实)
- 延伸阅读:interfaces 链接 → loading/extensions

### 4. loading.md(zh+en)
- parseDBMeta 节 MetaDefinitionBundle 描述改为"五个定义集合(表/列/视图/CHECK 约束/外键定义),存储介质由实现决定";DefaultMetaStore 压缩为"平台默认实现,从平台设计态存储读取",删五条 SQL/del_status 细节(深挖已在 reference/metastore-extension.md)
- 补充 MetaStore SPI 契约小节(自 interfaces.md 并入):load/loadByEntityName/loadByViewName 三方法 + MetaResourceProvider/MetaBootstrap 一句带过
- 缓存辨析表 L112 "platform_dev_table.cache_type" → "设计态配置的缓存类型(EntityMeta.cacheType,None/BackEnd/FrontEnd/BackEndAndFrontEnd)"

### 5. operations.md(zh+en)
- refreshDBMeta 触发场景表:控制器名/端点路径 → 概念化("设计态入口(表/列/视图设计器、物化视图管理)保存定义后"、"显式同步调用");保留 `getByEntityName(name, false)` 即席刷新
- L97 闭环句 "写 platform_dev_* 表 → 调 refreshDBMeta" → "设计态定义变更 → refreshDBMeta → 注册表即时生效,无需重启"
- API 表内 "/api/meta/conflicts、/api/meta/entityLiteMetas" 括注删除;双源一致性维护表去掉 /meta-sync.html 与 codegen 端点路径,保留 ConsistencyChecker/EntityJavaSourceGenerator 类名
- 延伸阅读:interfaces 链接 → extensions

### 6. extensions.md(zh+en)
- 新增"脚本引擎与 AI 通道"节(自 interfaces.md 并入):$gl.mql(删"方法面对齐 /meta/* 端点"表述,保留方法清单与 write-enabled 门控)、$gl.sql MetaTableLocationResolver(platform_dev_db_connect 行 → "连接定义(ConnectMeta)")、GFunction、MCP MetaModelTool(自工程链路表移入此节)
- 归档行 "引导到 /api/meta/list" → "引导到通用元数据查询通道"
- 延伸阅读去掉 interfaces 行(其余链接已有)

## 验证

1. grep 12 文件 `platform_dev|dev_table|dev_column|DevTable|DevViewController|/api/meta|character_maxinum_length|version_control` = 0 命中(代码标识符 entityMetadataMapFromDatabase/parseDBMeta 等除外)
2. grep 全站 `metadata/interfaces` = 0(删除后无悬挂引用)
3. `cd website && npm run build`:zh-cn locale 应 SUCCESS 零断链;en locale 已知失败源是并行会话的 entities 回退页——用日志 "source page path" 甄别确认无 metadata 来源页
4. 口语化禁词/显式锚点 grep 复查;zh/en 行数对齐复查
5. 完成后更新 memory(抽象化口径定案:框架章节禁 platform_dev_*,结构化数据映射叙事)