# 全局 DeleteMode 改回环境变量读取（类加载期固化）

## 设计

`GlobalContext.__DefaultDeleteMode__` 保持 `final static`，类加载时读取环境变量 `GEELATO_DELETE_MODE` 一次并固化：无环境变量/空 → 默认 `LOGIC`；值为 `logic|physical`（忽略大小写）→ 对应模式；非法值或 `auto` → `IllegalStateException` 启动即失败。无 setter，运行期不可动态改变——"启动期确定"而非运行期可变，与 GlobalContext 现有 `GEELATO_ENCRYPT_TYPE`/`GEELATO_DEFAULT_TENANT` 环境变量惯例一致。依赖方经启动脚本 `GEELATO_DELETE_MODE=physical` 调整，不改框架源码。

## 改动清单（上一轮 DeleteModeProvider 抽象类方案未实施，无残留）

1. **`GlobalContext`**：
   - 恢复常量 `__ENV_DELETE_MODE__ = "GEELATO_DELETE_MODE"`
   - `__DefaultDeleteMode__` = `resolveDefaultDeleteMode(getEnvOrDefault(__ENV_DELETE_MODE__, DeleteMode.LOGIC.name()))`
   - 包私有 `static DeleteMode resolveDefaultDeleteMode(String value)`（字符串入参便于单测）：空→LOGIC；`logic|physical` 忽略大小写解析；非法值或 auto → `IllegalStateException`（消息含环境变量名与当前值）
   - `getDefaultDeleteMode()` 不变，无 setter

2. **javadoc/错误提示同步**：
   - `DeleteCommands.resolve` 硬失败提示第三条出路改为"或将环境变量 GEELATO_DELETE_MODE 设为 physical 后重启"
   - `DeleteMode` 枚举、`@Entity` 注解、`EntityMeta`、`MetaFactory`（physicalDelete 重载 javadoc）中全局默认描述统一为"GlobalContext 固化常量，可由环境变量 GEELATO_DELETE_MODE 覆盖"

3. **测试**：新增 `cn.geelato.core.GlobalContextDeleteModeTest`（同包访问包私有方法）：null/空 → LOGIC；`physical`/`LOGIC` 忽略大小写 → 对应值；`auto` → 异常；非法串 → 异常。现有删除测试矩阵不动（进程环境变量未设，走默认 LOGIC 路径）

4. **文档三处**（工程 docs / 站点中文源 / 英文镜像）：优先级表格全局行改为——"全局默认：`GlobalContext`（代码固化，默认 `logic`），可由环境变量 `GEELATO_DELETE_MODE` 覆盖，类加载时读取一次固化，运行期不可变"

5. **验证与收尾**：`mvn test -pl geelato-core,geelato-orm -am -o` 全量回归（先 grep -a 检查并清理 ECJ 坏字节码）；memory 更新最终形态（环境变量为最终裁定，yml/setter/抽象类方案均否决）

## 不改动
- 实体级 `@Entity(deleteMode)`、调用级 `MetaFactory.physicalDelete(...)` / MQL `@physicalDelete` 优先级与实现不变
- `DeleteCommands` 解析逻辑不变（仍读 `GlobalContext.getDefaultDeleteMode()`）