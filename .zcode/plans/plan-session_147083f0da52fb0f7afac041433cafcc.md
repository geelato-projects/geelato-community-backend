# 物化视图改为“双记录 + 元数据加载物化优先”架构

## Context

调整物化视图的落地方式：**原视图行完全不动**。启用物化视图时，在 platform_dev_view **新增一条同名副本记录**（复制原视图数据，仅 connect_id 改为引擎连接、view_type=materialized、view_construct 存建表 SQL）；MetaManager 把视图数据加载进元数据时**同名以 materialized 行优先注册**——实体的 connectId 随之指向引擎，MQL 执行时经既有动态数据源路由链直达 RisingWave，调用方无感。回退=软删副本行（引擎 MV 保留，再启用免回填；用户已确认）。前端视图类型选项恢复为 default/custom/virtual（不选物化视图），物化视图 tab 常驻、以“是否启用”开关驱动。

探索已确认的核心缺口（现行为）：`parseDBMeta` 全量加载按 `entity_name+connect_id` 分组随表行消费——connect 指引擎的副本行会被整组丢弃；`refreshViewMeta` 逐条 removeOne+注册是“最后一条赢”且 SQL 无 ORDER BY 顺序不定；`parseViewEntity`/`ViewManager.addViewMeta` 先到先得无 viewType 判定。

## 后端（geelato-community）

### 1. MetaManager/ViewManager 物化优先加载（核心）

- `geelato-core/.../meta/MetaManager.java`
  - `parseViewEntity(TableView)`（L496-508）：同名冲突改为规则判定——**incoming 为 materialized → 覆盖已注册**（removeOne 后注册三处结构）；incoming 非物化且已注册实体来自 materialized → 跳过；双方都非物化 → 维持先到先得（原行为）。“已注册实体是否来自 materialized”复用 isMaterializedEntity 的 ViewMeta 判定逻辑（提取私有 helper）。
  - `refreshViewMeta(viewName)`（L193-199）：改为先统一 `removeOne(viewName)` 一次，再逐条 `parseViewEntity`——配合覆盖规则，任意加载顺序都收敛到 materialized，消除“最后一条赢”。
  - `parseDBMeta`（L130-171）：表循环之后追加一段——对 `allViewList` 按 view_name 分组逐条 `parseViewEntity`（幂等：已注册的被规则跳过/覆盖），使 connect 指引擎、未被表行消费的副本行进入注册；表循环内原有 `parseViewEntity(viewList)` 调用保留不动。
- `geelato-core/.../meta/ViewManager.java`（L29-33）：`addViewMeta` 与 MetaManager 同规则——materialized 覆盖既有非物化，其余先到先得。
- 只读门禁无需改：注册实体来自 materialized 行，`MetaManager.isMaterializedEntity` 自动识别（ViewMeta.viewType），`MaterializedViewGuard` 照常拦截写操作。

### 2. MaterializedViewService 副本模式重构（`geelato-web-platform/.../srv/mv/service/MaterializedViewService.java`）

- **createView 改造**：参数 viewName 定位原视图；前置校验改为 `requireOriginView`（同名行中 viewType≠materialized 的那条必须存在，否则硬失败“原视图不存在”）；引擎流程不变（ensureSource→词法改写→建 MV→内省列），recreate 语义增强——`recreate=false` 且引擎已存在同名 MV → 跳过创建直接内省复用（停用后再启用免回填），`recreate=true` → drop+create；平台侧改为**副本行 upsert**：存在 materialized 行则更新（connectId/viewConstruct=originSql/viewColumn=内省 JSON/enableStatus=1），不存在则新建——复制原视图行的 appId/tenantCode/entityName/title/seqNo，viewName 同名、viewType=materialized、connectId=引擎连接；`refreshDBMeta(viewName)`。
- **新增 `disable`**：查同名 materialized 行 → **通用软删**（BaseService.isDeleteModel：delStatus=1+deleteAt——不走 DevViewService 特化版，其 MySQL 方言 DDL 在引擎连接上不可执行）→ `refreshDBMeta(viewName)`（原视图行重新接管注册）。controller 加 `POST /model/mv/view/disable`。
- **drop 调整**：引擎 dropView（+可选 dropSource）+ 副本行通用软删 + `refreshDBMeta(viewName)`；**删除 bind/revertBind**（旧“单行改绑”入口废弃，避免双语义并存），controller 与前端 API 同步删除。
- `requireViewNameAvailable`/`requireView` 重写为按 viewType 区分的 `requireOriginView`/`findMaterializedView`（同名双行共存是新常态）。
- `RisingWaveMvEngine.precheck` 的 view-name-conflict 项：同名已存在改为 passed+提示“引擎内已存在同名物化视图（已启用或可重建）”——双行架构下同名不算冲突。

### 3. 后端测试

- `MqlMaterializedViewSqlTest` 扩展（geelato-maintenance）：同名 custom+materialized 两行**两种注册顺序**均收敛到 materialized 注册（断言实体 TableMeta.connectId 为引擎连接、SQL 按物理名直查）；removeOne 后仅 parse 原视图行 → 恢复原视图注册。
- 回归：core 全量、maintenance 视图相关（PfTest/MaterializedViewSqlTest）、web-platform（改写器/门禁）。

## 前端（geelato-front）

### 4. 回退“视图类型选物化”相关改动

- 两端 `view/searchTable.ts`：移除 materialized 选项（回 default/custom/virtual 三项）。
- 两端 `view/list.vue`：删“新建 物化视图”按钮；渲染数据本地过滤 `viewType==='materialized'` 行（副本行不独立出现在列表，由原视图的物化 tab 管理）。
- 两端表单（admin `view/model.vue` / IDE `view/form.vue`）：viewType select 恢复原条件（admin `formState==='add'`；IDE `formState=='add'&&!parameter.viewType`）；“视图语句”tab 恢复无条件显示；基础信息区 viewConstruct 表单项恢复原样（删 materialized 分支按钮）；删 `watch(viewType)` 跳 tab 逻辑；`validateViewColumn` 恢复原样；IDE“保存并同步视图/验证”条件恢复 `!=='virtual'`。

### 5. 物化 tab 常驻 + 开关模式

- 两端表单的“物化视图”tab 去掉 `v-if viewType==='materialized'`（常驻显示；add 态仍提示先保存）。
- `gl-runtime-core/.../composables/useMaterializedView.ts` 重构：
  - 新增 `enabled` 状态与 `loadEnabled()`（`queryViews({viewName, viewType:'materialized'})` 判副本行存在）、`disable()`（调 mvViewDisable）；
  - `initialize` 调整参数（去 entityName/entityTitle；`recreate` 由调用方传——开关首次启用传 false（引擎已有则复用），重建按钮传 true）；
  - 移除 originSql→viewConstruct 的 update:viewConstruct 双向同步（建表语句现在存副本行，不回写原视图）。
- 两端 `view/materialized.vue` 面板重构：
  - 顶部 `a-switch`“启用物化视图”（on=副本行存在）：off→on → popconfirm“将创建物化视图并启用”→ 配置校验（不全则提示并回弹开关）→ initialize(recreate=false)；on→off → popconfirm“停用后查询恢复原库视图，引擎物化视图保留”→ disable；
  - 配置区常驻（引擎连接过滤 dbType=risingwave、源库连接、源表 input-tag、建表语句 Monaco 预填原视图 viewConstruct）；按钮组：预检 / 初始化（重建，recreate=true）/ 检查（status+实查）。
- `gl-runtime-core/.../ModelApi.ts`：删 `mvViewBind`/`MvViewBindParams`；加 `mvViewDisable({viewName})`；`MvCreateViewParams` 去 entityName/entityTitle。

## 文档

`website/official-docs/zh-cn/dynamic-datasource/materialized-view.md` + EN 镜像：落位表与流程重写为“双记录 + 加载物化优先 + 启停开关语义”，删除 bind 节；`risingwave-engine.md` 微调（同名双行说明）。双 locale build 验证。

## 关键文件

| 端 | 文件 | 改动 |
|---|---|---|
| core | `MetaManager.java` | parseViewEntity 覆盖规则 / refreshViewMeta 统一清理 / parseDBMeta 追加注册 |
| core | `ViewManager.java` | addViewMeta 同规则覆盖 |
| web-platform | `MaterializedViewService.java` + `MaterializedViewController.java` | 副本模式 upsert / disable 端点 / 删 bind |
| web-platform | `engine/risingwave/RisingWaveMvEngine.java` | precheck 冲突项语义 |
| maintenance | `MqlMaterializedViewSqlTest.java` | 双行优先级两序 + 停用恢复 |
| front | 两端 `searchTable.ts`/`list.vue`/`model.vue`/`form.vue`/`materialized.vue` | 回退类型选项 + tab 常驻 + 开关模式 |
| front | `useMaterializedView.ts`/`ModelApi.ts` | enabled/disable + API 调整 |
| website | materialized-view.md（zh/en） | 架构描述重写 |

## 验证

1. 后端：core/orm/web-platform 编译安装 + core 全量、maintenance（PfTest + 扩展后的 MaterializedViewSqlTest）、web-platform 全部单测绿。
2. 前端：`webapps/gl-admin-arco-dt-std` 下 `pnpm type:check` + `pnpm build`。
3. 冒烟（环境可用时）：视图编辑 → 物化 tab 开关启用（初始化）→ platform_dev_view 出现同名 materialized 副本行 → `refreshDBMeta` 后 `/api/meta/list` 查询该视图实体走引擎连接（p6spy/日志确认）→ 写操作硬失败 → 开关停用 → 查询回原库视图 → 再启用（引擎 MV 复用免回填）→ 重建（改 SQL 后初始化按钮）。

## 明确不做

- 不删引擎 MV 于停用时（用户定案：软删副本行、引擎保留）；彻底清理走 drop。
- 列表对 materialized 行仅本地过滤，不改后端查询接口。
- 表实体的 viewMetas 仍按原逻辑挂原视图行（探索判定点 7），不在本期扩展。