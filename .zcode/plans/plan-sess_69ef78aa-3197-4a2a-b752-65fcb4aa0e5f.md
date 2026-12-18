# 路由器重构:普通顶层 fuzzymatch 条件走索引 + 修正 AND 多条件等价性缺陷

## 背景
- 需求:顶层单条件(非 @b 组)的 `fuzzymatch|gt:0` 也要走路由——**当前已支持**(collect 顶层分支),但复查发现一个等价性缺陷:**多个顶层 fuzzymatch 条件(AND 关系)被替换成同一个 id 集合**,`soNo~kw AND mblNo~kw` 语义被悄悄变成 OR。顺带:当前实现还要求全部条件关键字一致才路由,过严。
- 你要加的 `fields[4]=containerNo` 是配置修正,与本项代码改动配合生效。

## 改动(仅 LuceneFuzzymatchRouter,平台文件不动)

### 1. 顶层单条件:逐条件独立判定与检索
- 每个顶层 `fuzzymatch|gt:0` 条件独立走:列映射 → 关键字边界(元字符/词长/拆词一致)→ 检索(单字段×terms)→ **该位置独立替换** `id IN (该条件自己的集合)`;
- AND 语义由各条件独立集合保持:`id IN (A) AND id IN (B)` ≡ `(so~kw) AND (mbl~kw)`,严格等价;
- **各条件关键字可不同**(不再要求统一 pattern);
- **部分路由**:某条件不可路由(如列不在域)只保留该条件走 REGEXP 兜底,其余条件照常替换——`id IN (...) AND (col REGEXP ?)` 等价成立,覆盖面更大;每个放弃原因照旧记 info 日志。

### 2. or 子组:行为不变
组内全部 fuzzymatch|gt:0 且关键字一致才整组替换(同关键字×多字段 OR 检索模型);混合组/关键字不一致整组保留。

### 3. 结构调整
- 删除 `collect()/Candidates/tryRoute/replaceAll`,拆为 `routeSingle`(单条件)、`routeGroup`(or 组)、`checkCondition`(可路由性判定,含原因日志)、`searchIds`(检索+截断判定)、`buildInFilter`(空结果用不可命中值,同原语义);
- 异常语义:已完成的替换保留(等价成立),异常时未处理条件走兜底。

## 验证
- geelato-search-lucene 全部既有测试(19)回归;
- 新增路由单测(内存 Lucene + 测试实体):顶层单条件替换、**多顶层 AND 各自独立集合**(修复的缺陷回归)、条件部分可路由时混合 SQL 形态、or 组整组、列不在域时条件保留;
- install 到本地仓库。

## 你侧配套动作(配置,不改代码)
`geelato.search.domains[0].fields` 补 `containerNo`(或按数据来源配 children),重启后 `POST /api/search/reindex/order` 重建,再复现搜索。

## 不做的事
- 不改平台 SQL 生成逻辑与兜底语义(开关开→未路由走 REGEXP;开关关→原函数)。