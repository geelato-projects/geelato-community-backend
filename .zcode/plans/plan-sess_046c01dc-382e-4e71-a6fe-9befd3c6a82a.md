# DataSourceInterceptor 默认数据源解析修复(v2,补上 null 终点洞)

## 根因回顾

`@Before("@within || @annotation")` 只匹配类/方法级注解,而全库 4 处 `@UseDynamicDataSource` 均为字段级注入标记,`DEFAULT_DATA_SOURCE` 从未生效(非上次改造引入)。现行 `resolveDataSourceKey` 在实体解析不到且默认值为空时返回 null,路由只能靠 `AbstractRoutingDataSource` 的 defaultTarget 隐式兜底——即用户指出的"默认数据源为空还往外返 null"的问题。

## 改动一:DataSourceInterceptor(geelato-orm)

文件:`geelato-orm/src/main/java/cn/geelato/datasource/interceptor/DataSourceInterceptor.java`

重构 `resolveDataSourceKey`,解析链终点保证为具体 key、**永不返回 null**:

```
类/方法级注解值(DEFAULT_DATA_SOURCE)
  > 实体 connectId/catalog 映射(entityDataSourceResolver)
  > 外层已显式设置的 key(DynamicDataSourceHolder,原样返回,不覆盖——
      保护 SqlKeyController.switchDbByConnectId、执行器 withDataSource 的嵌套切库)
  > 平台默认 key(DataSourceManager.getDefaultDataSourceKey(),启动时 OrmAutoConfiguration 写入)
  > 硬兜底 "primary"
```

- 新增 `resolveDefaultDataSourceKey()` 私有方法承载后三级兜底
- `resolveDataSourceKey` 放宽为 package-private 以便单测
- `@Before` javadoc 注明:字段级注解仅为 dynamicDao 注入标记,不触发本切面
- 新增 import `cn.geelato.core.ds.DataSourceManager`(orm→core 方向合法)

对外行为等价性:holder 为空时显式路由 primary(与原 defaultTarget 兜底同一数据源);holder 有值时设置同值(与原 no-op 等价)。唯一语义增强:若平台默认 key 配置为非 primary,将按配置路由(修复"配置了默认数据源却被无视"的隐性缺陷)。

## 改动二:新增 DataSourceInterceptorTest(geelato-orm)

文件:`geelato-orm/src/test/java/cn/geelato/datasource/interceptor/DataSourceInterceptorTest.java`

五个用例:
1. raw-SQL 调用 + holder 空 + 平台默认 "primary" → 返回 "primary"(非 null)
2. raw-SQL 调用 + holder 空 + 平台默认也为空(用户指出的场景)→ 仍返回硬兜底 "primary",绝不 null
3. holder 已有外层显式 key "connect-b" → 原样返回 "connect-b"(不覆盖)
4. DEFAULT_DATA_SOURCE 有注解作用域值(反射设置)→ 注解值最优先
5. 实体无法解析出数据源 + holder 空 → 返回平台默认 key

@AfterEach 清理 holder、单例 defaultDataSourceKey、反射清理 DEFAULT_DATA_SOURCE,避免单例/ThreadLocal 污染其他测试。

## 验证

- `mvn -pl geelato-orm -am test -Dtest='DataSourceInterceptorTest,OrmDynamicDataSourceAutoConfigurationTest,MetaNativeSqlTest,MetaResultMappingTest' -Dsurefire.failIfNoSpecifiedTests=false`(reactor 含 core 上次改动)
- 预期全部通过