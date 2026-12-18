# 分页 count SQL 冗余消除(仅 MQL 链路 /meta/list)

## 背景与结论
每次 `/meta/list` 产生 2 条 SQL(数据 + count),`RuleService.queryForMapList` 在数据查询后**无条件**跟发 `dao.queryTotal`(RuleService.java:112-113/123-124);`queryForMultiMapList` 同样(204-205)。**本次只修 MQL 链路,Dao.pageQueryResult 与 fluent(DefaultMetaCommandExecutor)均不动。**

三种场景下 count 结果可从数据行**数学精确推导**,跳过后 `total` 与现值完全一致,前端零感知:
- **R0 全量查询**(未传 `@p`,isPagingQuery()==false):数据 SQL 无 limit 返回全量,count 恒等于行数;
- **R1 主键 eq 检索**(指定 id):结果 ≤1 行 → total = 行数(你的"@p=1,1 + id"场景命中此条);
- **R2 首页未满**(pageNum==1 且 rows < pageSize):后面必然无更多行 → total = 行数。

未获批的语义变更不做:**纯 `@p=1,1` 无 id 且恰好返回满 1 行**时真实总数可能 >1,不可推导,仍发 count(total 不撒谎)。

## 实现步骤

### 1. 新增 core 判定工具类(纯静态)
`geelato-core/src/main/java/cn/geelato/core/orm/PageTotalStrategy.java`:
- `totalDerivableFromRows(QueryCommand, int rowNum)`:R0 || R2;
- `uniqueKeyBounded(QueryCommand, MetaManager)`:R1 前置判定(数据查询前算好):
  - `foreignFields` 非空、`joins` 非空、出现 `Filter.isRefField()` 条件 → false(left join/join 会让 1 行主记录放大成多行,limit 截断后 rows.size() 可能 < count);
  - 递归 where:**只沿 logic==and 的组**(or 组破坏 ≤1 上界);operator==eq 且字段解析到 `em.getId()`(镜像 `MetaBaseSqlProvider.buildConditions` 的 `em.getFieldMeta(field)` 解析,解析异常按不满足处理)→ true;
  - 实体无 id(视图等)→ false。
- 类 javadoc 写明三规则的精确性边界;宁可漏跳(多发一次 count,同现状)不可错跳。

### 2. MQL 链路:`RuleService`(geelato-web-platform)
`queryForMapList`(105-128)、`queryForMultiMapList`(183-220):
- 查询前:`boolean bounded = PageTotalStrategy.uniqueKeyBounded(command, metaManager);`
- 查询后:`Long total = (bounded || totalDerivableFromRows(command, list.size())) ? (long) list.size() : dao.queryTotal(boundPageSql);`
- 缓存路径:派生 total 照常 `putCache(kTotal,...)`,缓存命中行为一致;
- 跳过时打一条 DEBUG(entityName/pageNum/pageSize/行数)。

### 3. 测试
- geelato-core 单测 `PageTotalStrategyTest`:R0/R2 各分支(含 pageNum=2 未满→false、行数==pageSize→false)、R1(主键 eq 字段名/列名→true;or 组内 eq→false;foreignFields/joins/ref→false;视图→false);
- geelato-mql-test 单测(不起 DB):以可覆写的 Dao 桩验证 queryForMapList 可推导场景不调 queryTotal 且 total==list.size(),不可推导场景仍调;
- 等价性 IT(MySQL 容器,本地无 Docker 标记不跑、有环境补跑,同 FuzzymatchEquivalenceIT 模式):断言派生 total == 真实 count。

### 4. 明确不做
- `Dao.pageQueryResult`、fluent 链路(`DefaultMetaCommandExecutor`)不动;
- 不加配置开关(数学等价变换,必然行为);
- 不改 `BoundPageSql` 结构、不改响应结构(total 恒为数值且恒等原 count);
- 验证编译用 mvn 增量 compile(Windows 勿 clean,IDE 锁 target)。

## 影响面
`/meta/list`、`/meta/list-multi`——高频的全量列表、id 详情、小结果集首页请求各省一条 count SQL;行为(total 值)与现状完全一致。