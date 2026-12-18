-- =====================================================================
-- platform_dev 元数据慢查询诊断（A 只读测量 / B 判定口径 / C 清理模板）
-- 背景：启动 parseDBMeta 耗时 2026-11-20 23:02 ≈ 1s → 2026-11-25 18:02 起 ≈ 105s。
--       Hikari 泄漏告警定位慢查询为：
--         select * from platform_dev_table where del_status=0            （含 view_sql longtext）
--         select * from platform_dev_view where del_status=0 and (...)  （含 view_construct mediumtext + view_column json）
--       解析代码自 2026-08-14 未变，判定为数据侧/远端库劣化。
-- 用法（A 段只读，可直接整文件执行）：
--   mysql -h 47.115.225.236 -P 5310 -u <user> -p geelato < platform-dev-meta-slow-2026-11-27.sql
-- =====================================================================

-- ============ A. 只读测量 ============

-- A1 五表行数与大字段字节量（判定：行数爆炸 vs 大字段载荷）
SELECT 'platform_dev_table' src, COUNT(*) cnt, SUM(del_status=0) live,
       ROUND(SUM(LENGTH(view_sql))/1048576,1) fat_mb, ROUND(MAX(LENGTH(view_sql))/1024,0) max_kb
FROM platform_dev_table
UNION ALL
SELECT 'platform_dev_view.construct', COUNT(*), SUM(del_status=0),
       ROUND(SUM(LENGTH(view_construct))/1048576,1), ROUND(MAX(LENGTH(view_construct))/1024,0)
FROM platform_dev_view
UNION ALL
SELECT 'platform_dev_view.vcolumn', COUNT(*), SUM(del_status=0),
       ROUND(SUM(LENGTH(view_column))/1048576,1), ROUND(MAX(LENGTH(view_column))/1024,0)
FROM platform_dev_view
UNION ALL
SELECT 'platform_dev_column', COUNT(*), SUM(del_status=0),
       ROUND(SUM(LENGTH(column_default)+LENGTH(type_extra))/1048576,1),
       ROUND(MAX(LENGTH(column_default))/1024,0)
FROM platform_dev_column
UNION ALL
SELECT 'platform_dev_table_check', COUNT(*), SUM(del_status=0), 0, 0 FROM platform_dev_table_check
UNION ALL
SELECT 'platform_dev_table_foreign', COUNT(*), SUM(del_status=0), 0, 0 FROM platform_dev_table_foreign;

-- A2 表物理体积
SELECT table_name, table_rows, ROUND(data_length/1048576,1) data_mb, ROUND(index_length/1048576,1) index_mb
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name LIKE 'platform_dev_%'
ORDER BY data_length DESC;

-- A3 大字段 Top10 行（定位异常大行与写入者/写入时间）
SELECT entity_name, view_name, view_type, del_status, enable_status, app_id, creator,
       update_at, LENGTH(view_construct) bytes, LEFT(view_construct, 120) head
FROM platform_dev_view
WHERE del_status = 0
ORDER BY LENGTH(view_construct) DESC
LIMIT 10;

SELECT entity_name, table_name, app_id, creator, update_at, LENGTH(view_sql) bytes
FROM platform_dev_table
WHERE del_status = 0
ORDER BY LENGTH(view_sql) DESC
LIMIT 10;

-- A4 近期写入分布（判定劣化发生窗口与来源）
SELECT app_id, creator, COUNT(*) cnt, MIN(create_at) first_at, MAX(update_at) last_at,
       ROUND(SUM(LENGTH(view_construct))/1048576,1) construct_mb
FROM platform_dev_view
GROUP BY app_id, creator
ORDER BY SUM(LENGTH(view_construct)) DESC
LIMIT 15;

-- A5 服务端执行耗时 vs 端到端耗时（判定：网络传输 vs 服务端慢）
--     端到端 = 应用侧计时（启动日志 meta-store-load [...] cost= 或 /log/sql 的 took）
SELECT LEFT(DIGEST_TEXT, 90) sql_head, COUNT_STAR,
       ROUND(SUM_TIMER_WAIT/1e12,1) sum_s, ROUND(AVG_TIMER_WAIT/1e9,0) avg_ms,
       SUM_ROWS_EXAMINED rows_examined, SUM_ROWS_SENT rows_sent
FROM performance_schema.events_statements_summary_by_digest
WHERE SCHEMA_NAME = DATABASE()
  AND (DIGEST_TEXT LIKE '%platform_dev_table%' OR DIGEST_TEXT LIKE '%platform_dev_view%'
       OR DIGEST_TEXT LIKE '%platform_dev_column%')
ORDER BY SUM_TIMER_WAIT DESC
LIMIT 10;

-- ============ B. 判定口径 ============
-- 1) A1/A3 中 construct/view_sql 总量达数十 MB 或出现单行数百 KB~MB 级 ⇒ 大字段载荷问题
--    ⇒ 下一轮代码方案：启动查询显式列清单裁剪 view_construct/view_sql + 查询期按需补装
-- 2) A1 行数异常（view/table 达数千行）且 A4 集中在特定 app_id/creator ⇒ 垃圾行 ⇒ 走 C 段清理
-- 3) A5 avg_ms 本身巨大（数万 ms+）而 A1 字节量正常 ⇒ 服务端慢（锁等待/IO/共享库负载）
--    ⇒ 抓慢窗口执行 SHOW PROCESSLIST; SELECT * FROM sys.innodb_lock_waits;

-- ============ C. 清理模板（默认注释；条件以 A 段实测数字为准，确认后逐条手工执行） ============
-- C1 备份目标行（先备份后删除，可回滚）
-- CREATE TABLE IF NOT EXISTS platform_dev_view_bak_20261127 AS
--   SELECT * FROM platform_dev_view WHERE <清理条件>;
-- C2 清理
-- DELETE FROM platform_dev_view WHERE <清理条件>;
-- C3 误删恢复
-- INSERT INTO platform_dev_view SELECT * FROM platform_dev_view_bak_20261127 WHERE <恢复条件>;
