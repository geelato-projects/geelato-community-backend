---
title: 扩展模型
sidebar_label: 扩展模型
---

# 扩展模型

一张表的字段不够放,又不想动主表的结构——扩展模型解决的就是这个问题。给主实体配一张 1:1 的扩展表,扩展字段全部落在扩展表里,但读写仍然只对主实体进行:查询自动把扩展表的列合并进来,保存自动拆到对应的表,前端拿到手的行和普通宽表没有区别。

整件事只需要在一个地方声明:扩展实体的类上加 `@ExtensionOf`。**主实体的类、主表的结构、主实体的元数据都不用改一行。**

## 和外键的区别

扩展模型和外键都描述"两张表的关系",但语义完全不同:

| | 外键(`@ForeignKey`) | 扩展模型(`@ExtensionOf`) |
| --- | --- | --- |
| 关系 | N:1 引用——主表的一列指向目标表的一行 | 1:1 附属——扩展表是主表的一部分,只是放在另一张表里 |
| 目标表的身份 | 独立实体,有自己的生命周期,可以单独读写 | 主实体的附属,**不能单独读写** |
| 谁发起 | 主实体声明外键列 | 扩展实体声明自己从属于谁 |
| 典型场景 | 订单引用用户、部门引用公司 | 给既有实体加一批字段而不改主表 |

一句话:外键的目标表是"另一个业务对象",扩展表是"主实体的一部分"。因为扩展表没有独立生命周期,平台在所有数据通道上禁止直接读写扩展实体——直接往扩展表插一行,没有对应的主表行,就是一行孤儿数据。你读写主实体,扩展表随之被读写。

## 声明扩展实体

注解在 `cn.geelato.lang.meta` 包,与 `@Entity` 配合使用:

```java
// 扩展一:共享主键模式(默认)
@Entity(name = "platform_order_ext", table = "platform_order_ext")
@ExtensionOf(Order.class)                    // 我从属于 Order
public class OrderExt {
    @Id
    private String id;                       // = platform_order.id,两边共用同一个主键值
    @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
    private String remark;
    @Col(name = "priority", dataType = "INT")
    private Integer priority;
}

// 扩展二:外键列模式
@Entity(name = "platform_order_fin_ext", table = "platform_order_fin_ext")
@ExtensionOf(value = Order.class, joinColumn = "order_id")
public class OrderFinExt {
    @Id
    private String id;                       // 自己的主键
    @Col(name = "order_id", dataType = "VARCHAR", charMaxlength = 64)
    private String orderId;                  // = platform_order.id
    @Col(name = "invoice_title", dataType = "VARCHAR", charMaxlength = 255)
    private String invoiceTitle;
}
```

注解的三个属性:

| 属性 | 默认 | 说明 |
| --- | --- | --- |
| `value` | `void.class` | 主实体的 Java 类。与 `entityName` 二选一,Class 优先 |
| `entityName` | `""` | 主实体的注册名。主实体是 DB 源实体(没有 Java 类)时用这个声明 |
| `joinColumn` | `"id"` | 扩展表一侧的关联列。默认 `id` 就是共享主键模式;指定成 `order_id` 这样的列,就切换成外键列模式 |

一个主实体可以挂多个扩展实体,按注册顺序各生成一个 JOIN。两种关联模式可以混用。扩展表的建表 DDL 由你负责(用平台建表工具或手工建),框架在启动时做这些校验,不通过就直接拒绝启动:

- 扩展实体和主实体必须在同一个数据源上(`connectId` 一致,都缺省时视为同在主库)——一期只支持同库,JOIN 才能一次完成
- `joinColumn` 指定的列必须存在于扩展实体
- 不能链式扩展(A 扩展 M、B 又扩展 A)
- 主实体已有指向扩展表的外键时,这张表不能同时再当扩展表(两种语义矛盾,二选一)

## 读:查询主实体,扩展字段自然出现

对主实体的 MQL 查询里,扩展字段就是普通字段——可以出现在筛选、排序里,分页计数也照常:

```json
{
  "platform_order": {
    "priority|gte": "2",
    "paid_amount|gt": "0",
    "@order": "priority|-,paid_amount|-",
    "@p": "1,20"
  }
}
```

框架生成的 SQL 会自动把扩展表 LEFT JOIN 进来(有几个扩展就 JOIN 几张):

```sql
select t0.*, t1.`remark`, t1.`priority`,
       t2.`invoice_title`, t2.`paid_amount`
from platform_order t0
left join platform_order_ext t1     on t0.`id` = t1.`id`
left join platform_order_fin_ext t2 on t0.`id` = t2.`order_id`
where t1.`priority` >= 2 and t2.`paid_amount` > 0
order by t1.`priority` desc, t2.`paid_amount` desc
limit 20 offset 0
```

返回行里,扩展字段与主表字段平铺在一起。没写过扩展字段的记录,扩展表里没有对应的行,读出来的扩展字段就是 `NULL`,语义一致。这条链路对 dao、Fluent API、MQL 三种查询方式同时生效——它们共用同一个 SQL 生成器。

## 写:一次提交,多表落库

保存主实体时把扩展字段混在一起提交即可,框架按字段归属拆开,在同一个事务里逐表写入:

```json
{
  "platform_order": {
    "title": "样品采购单",
    "remark": "加急处理",
    "priority": 3,
    "invoice_title": "某某科技有限公司"
  }
}
```

实际执行:

```sql
insert into platform_order (id, title) values (?, ?)
insert into platform_order_ext (id, remark, priority, ...) values (?, ?, ?, ...)
insert into platform_order_fin_ext (id, order_id, invoice_title, ...) values (?, ?, ?, ...)
```

写入规则:

- **有值才写**:提交里不含某个扩展的字段,那个扩展表就不会有动作,不产生空行
- **upsert**:更新时如果扩展表里还没有对应的行,update 影响零行后自动转为插入补上
- 关联列的值由框架从主实体主键填充,不接收提交值——关联关系不会被写坏
- 删除主实体时,扩展表的对应行(或逻辑删除标记)在同一次事务里跟随处理

## 重名字段:主实体管辖

扩展实体通常和主实体继承同样的基类,`create_at`、`update_at`、`creator`、`del_status` 这些字段天然两边都有。这是预期内的常态,不需要任何处理:

- 与主实体(或其他扩展)重名的字段由**主实体管辖**——不参与读合并输出,你读到的 `create_at` 永远是主表的值
- 提交里的重名字段归主实体(和现在不使用扩展模型时完全一样)
- 扩展表自己的这些列,由保存链路的字段填充机制维护,逻辑删除也依赖它们存在

换句话说,扩展实体可以放心地继承带审计字段的基类,什么都不用排除。

## 扩展实体不能单独读写

所有数据通道都会拒绝直接操作扩展实体,错误信息会告诉你通过哪个主实体走:

```json
{ "platform_order_ext": { "remark|eq": "x" } }
```

```
实体 platform_order_ext 是 platform_order 的扩展模型(@ExtensionOf),
不支持独立查询,请通过主实体操作。
```

覆盖的通道包括 MQL 查询/保存/删除、dao 的模型级方法、Fluent API——`MetaQuery`/`MetaInsert` 直接指向扩展实体同样被拒。元数据管理类接口(查看实体定义、生成 DDL 等)不受影响,扩展实体对管理端可见。

## 适用范围

- 读写主实体的 REST/MQL 通道、dao 查询、Fluent 查询:扩展合并自动生效
- 扩展实体必须是 Java 类实体(DB 源实体可以先当主实体,被扩展的一方)
- 扩展表与主表同库
- `queryList(Class)` 这类按实体类反序列化结果的查询,扩展字段没有落点(类上没有对应属性),需要扩展字段时用返回 Map 的查询方式
