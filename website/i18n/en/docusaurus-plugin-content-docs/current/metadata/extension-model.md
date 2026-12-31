---
title: Extension Model
sidebar_label: Extension Model
---

# Extension Model

When one table runs out of columns and you do not want to touch the main table's structure, the extension model solves exactly that. Attach a 1:1 extension table to a main entity; all extension fields live in that table, yet reads and writes still target the main entity only: queries automatically merge the extension table's columns in, saves automatically split values across the tables, and the rows the front end receives look no different from a plain wide table.

The whole thing is declared in one place: an `@ExtensionOf` annotation on the extension entity's class. **The main entity's class, the main table's structure, and the main entity's metadata stay untouched.**

## How it differs from a foreign key

Both describe "a relationship between two tables", but the semantics are entirely different:

| | Foreign key (`@ForeignKey`) | Extension model (`@ExtensionOf`) |
| --- | --- | --- |
| Relationship | N:1 reference — a column in the main table points at a row of the target table | 1:1 attachment — the extension table *is part of* the main table, just stored in another table |
| Target's identity | An independent entity with its own lifecycle; readable and writable on its own | An appendage of the main entity; **cannot be read or written on its own** |
| Who declares it | The main entity declares the foreign key column | The extension entity declares whom it belongs to |
| Typical case | An order references a user; a department references a company | Adding a batch of fields to an existing entity without touching the main table |

In one sentence: a foreign key's target is "another business object", while an extension table is "part of the main entity". Because an extension table has no independent lifecycle, the platform rejects direct reads and writes of extension entities on every data channel — inserting a row into the extension table without a matching main-table row leaves an orphan. You operate the main entity; the extension table follows.

## Declaring an extension entity

The annotation lives in the `cn.geelato.lang.meta` package and works together with `@Entity`:

```java
// Extension one: shared primary key mode (default)
@Entity(name = "platform_order_ext", table = "platform_order_ext")
@ExtensionOf(Order.class)                    // I belong to Order
public class OrderExt {
    @Id
    private String id;                       // = platform_order.id — both sides share the same key value
    @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
    private String remark;
    @Col(name = "priority", dataType = "INT")
    private Integer priority;
}

// Extension two: foreign-key column mode
@Entity(name = "platform_order_fin_ext", table = "platform_order_fin_ext")
@ExtensionOf(value = Order.class, joinColumn = "order_id")
public class OrderFinExt {
    @Id
    private String id;                       // its own primary key
    @Col(name = "order_id", dataType = "VARCHAR", charMaxlength = 64)
    private String orderId;                  // = platform_order.id
    @Col(name = "invoice_title", dataType = "VARCHAR", charMaxlength = 255)
    private String invoiceTitle;
}
```

The annotation has three attributes:

| Attribute | Default | Description |
| --- | --- | --- |
| `value` | `void.class` | The main entity's Java class. Mutually exclusive with `entityName`; the class takes precedence |
| `entityName` | `""` | The main entity's registered name. Use this when the main entity is a DB-source entity (no Java class) |
| `joinColumn` | `"id"` | The join column on the extension side. The default `id` means shared primary key mode; naming a column such as `order_id` switches to foreign-key column mode |

One main entity can carry multiple extension entities; each produces one JOIN in registration order, and the two join modes can be mixed. You are responsible for the extension tables' DDL (via the platform table tools or by hand). At startup the framework validates the binding and refuses to start when any check fails:

- The extension entity and the main entity must sit on the same datasource (`connectId` matches; both blank counts as the primary database) — same-database only for now, so a single JOIN can do the merge
- The column named by `joinColumn` must exist on the extension entity
- No chaining (A extends M, then B extends A)
- If the main entity already has a foreign key pointing at the extension table, that table cannot also be an extension — the two semantics conflict, pick one

## Reading: query the main entity, extension fields just appear

In an MQL query against the main entity, extension fields are ordinary fields — usable in filters and sorting, with paging counts working as usual:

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

The generated SQL LEFT JOINs every extension table automatically (one JOIN per extension):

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

Returned rows flatten extension fields together with main-table fields. Records that never wrote extension values have no row in the extension table, so those fields read as `NULL` — one consistent semantic. This path works for dao, the Fluent API, and MQL alike, since all three share the same SQL generator.

## Writing: one submission, multiple tables

Save the main entity with extension fields mixed in; the framework splits them by ownership and writes each table within one transaction:

```json
{
  "platform_order": {
    "title": "Sample purchase order",
    "remark": "Expedited",
    "priority": 3,
    "invoice_title": "Example Tech Co., Ltd."
  }
}
```

What actually executes:

```sql
insert into platform_order (id, title) values (?, ?)
insert into platform_order_ext (id, remark, priority, ...) values (?, ?, ?, ...)
insert into platform_order_fin_ext (id, order_id, invoice_title, ...) values (?, ?, ?, ...)
```

Write rules:

- **Write only when values exist**: if the submission contains no field of some extension, that extension table sees no action and no empty row is created
- **Upsert**: on update, if the extension table has no matching row yet, the zero-row update automatically flips into an insert
- The join column's value is filled by the framework from the main entity's primary key and never taken from the submission — the association cannot be broken by input
- Deleting the main entity processes the extension rows (or their logical-delete markers) in the same transaction

## Field name clashes: governed by the main entity

Extension entities usually share the same base class as the main entity, so `create_at`, `update_at`, `creator`, `del_status` naturally exist on both sides. This is expected and needs no handling at all:

- Fields that share a name with the main entity (or another extension) are **governed by the main entity** — they take no part in read merging; the `create_at` you read is always the main table's value
- Clashing fields in a submission belong to the main entity (exactly as before you used the extension model)
- The extension table's own copies of those columns are maintained by the save-path field fillers, and logical deletion relies on their presence

In other words, an extension entity can safely extend a base class carrying audit fields, with nothing to exclude.

## Extension entities cannot be read or written directly

Every data channel rejects direct operations on an extension entity, and the error tells you which main entity to go through:

```json
{ "platform_order_ext": { "remark|eq": "x" } }
```

```
Entity platform_order_ext is an extension model of platform_order (@ExtensionOf);
standalone queries are not supported — operate the main entity instead.
```

Covered channels include MQL query/save/delete, dao model-level methods, and the Fluent API — `MetaQuery`/`MetaInsert` pointing straight at an extension entity is rejected the same way. Metadata management endpoints (viewing entity definitions, generating DDL) are unaffected; extension entities remain visible to the management side.

## Scope

- REST/MQL channels, dao queries, and Fluent queries against the main entity: extension merging applies automatically
- An extension entity must be a Java-class entity (a DB-source entity can be the main entity — the side being extended)
- The extension table lives in the same database as the main table
- Queries that deserialize results into an entity class (such as `queryList(Class)`) have nowhere to put extension fields (the class has no matching property); use the Map-returning query styles when you need them
