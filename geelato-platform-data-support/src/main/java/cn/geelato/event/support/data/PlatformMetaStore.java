package cn.geelato.event.support.data;

import cn.geelato.core.constants.ColumnDefault;
import cn.geelato.core.meta.model.column.ColumnMeta;
import cn.geelato.core.meta.model.entity.TableCheck;
import cn.geelato.core.meta.model.entity.TableForeign;
import cn.geelato.core.meta.model.entity.TableMeta;
import cn.geelato.core.meta.model.view.TableView;
import cn.geelato.core.meta.spi.MetaDefinitionBundle;
import cn.geelato.core.meta.spi.MetaStore;
import cn.geelato.core.orm.Dao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 平台元数据表的 MetaStore 实现（企业共享数据适配，供独立 Worker 使用）。
 * SQL 与主服务 DefaultMetaStore 完全一致，保证两侧元数据视图同源；
 * 不带组件 stereotype，由宿主显式装配并注入主库 Dao。
 */
public class PlatformMetaStore implements MetaStore {

    private static final Logger log = LoggerFactory.getLogger(PlatformMetaStore.class);

    private static final String SQL_TABLE_LIST = String.format(
            "select * from platform_dev_table where del_status =%d", ColumnDefault.DEL_STATUS_VALUE);
    private static final String SQL_COLUMN_LIST_BY_TABLE = String.format(
            "select * from platform_dev_column where del_status=%d", ColumnDefault.DEL_STATUS_VALUE);
    private static final String SQL_VIEW_LIST_BY_TABLE = String.format(
            "select * from platform_dev_view where del_status=%d and (view_type <> 'materialized' or ifnull(enable_status, %d) = %d)",
            ColumnDefault.DEL_STATUS_VALUE, ColumnDefault.ENABLE_STATUS_VALUE, ColumnDefault.ENABLE_STATUS_VALUE);
    private static final String SQL_FOREIGN_LIST_BY_TABLE = String.format(
            "select * from platform_dev_table_foreign where del_status=%d", ColumnDefault.DEL_STATUS_VALUE);
    private static final String SQL_CHECK_LIST_BY_TABLE = String.format(
            "select * from platform_dev_table_check where del_status=%d", ColumnDefault.DEL_STATUS_VALUE);

    private final Dao dao;

    public PlatformMetaStore(Dao dao) {
        this.dao = dao;
    }

    @Override
    public MetaDefinitionBundle load(Map<String, String> params) {
        String sql = SQL_TABLE_LIST;
        if (params != null && !params.isEmpty()) {
            for (Map.Entry<String, String> entry : params.entrySet()) {
                if (entry.getValue() != null && !entry.getValue().isBlank()) {
                    sql = String.format("%s and find_in_set(%s, '%s')", sql, entry.getKey(), entry.getValue());
                }
            }
        }
        final String tableListSql = sql;
        // 5 条元数据查询互相独立，并行执行以缩短加载耗时（JdbcTemplate 与连接池均线程安全）。
        ExecutorService pool = Executors.newFixedThreadPool(5, r -> {
            Thread t = new Thread(r, "worker-meta-store-load");
            t.setDaemon(true);
            return t;
        });
        try {
            long startAt = System.currentTimeMillis();
            CompletableFuture<List<TableMeta>> tables = CompletableFuture.supplyAsync(
                    () -> queryTimed("platform_dev_table", tableListSql, PlatformMetaStore::toTableList), pool);
            CompletableFuture<List<ColumnMeta>> columns = CompletableFuture.supplyAsync(
                    () -> queryTimed("platform_dev_column", SQL_COLUMN_LIST_BY_TABLE, PlatformMetaStore::toColumnList), pool);
            CompletableFuture<List<TableView>> views = CompletableFuture.supplyAsync(
                    () -> queryTimed("platform_dev_view", SQL_VIEW_LIST_BY_TABLE, PlatformMetaStore::toViewList), pool);
            CompletableFuture<List<TableCheck>> checks = CompletableFuture.supplyAsync(
                    () -> queryTimed("platform_dev_table_check", SQL_CHECK_LIST_BY_TABLE, PlatformMetaStore::toCheckList), pool);
            CompletableFuture<List<TableForeign>> foreigns = CompletableFuture.supplyAsync(
                    () -> queryTimed("platform_dev_table_foreign", SQL_FOREIGN_LIST_BY_TABLE, PlatformMetaStore::toForeignList), pool);
            CompletableFuture.allOf(tables, columns, views, checks, foreigns).join();
            log.info("worker-meta-store-load total cost={}ms", System.currentTimeMillis() - startAt);
            return new MetaDefinitionBundle(
                    tables.join(), columns.join(), views.join(), checks.join(), foreigns.join());
        } finally {
            pool.shutdownNow();
        }
    }

    private <T> List<T> queryTimed(String label, String sql, Function<List<Map<String, Object>>, List<T>> converter) {
        long startAt = System.currentTimeMillis();
        List<Map<String, Object>> rows = dao.getJdbcTemplate().queryForList(sql);
        log.info("worker-meta-store-load [{}] rows={}, cost={}ms", label, rows.size(), System.currentTimeMillis() - startAt);
        return converter.apply(rows);
    }

    @Override
    public MetaDefinitionBundle loadByEntityName(String entityName) {
        String tableListSql = SQL_TABLE_LIST;
        if (entityName != null && !entityName.isBlank()) {
            tableListSql = String.format(SQL_TABLE_LIST + " and entity_name='%s'", entityName);
        }
        List<Map<String, Object>> tableRows = dao.getJdbcTemplate().queryForList(tableListSql);
        if (tableRows.isEmpty()) {
            return new MetaDefinitionBundle(List.of(), List.of(), List.of(), List.of(), List.of());
        }
        Map<String, Object> table = tableRows.get(0);
        Object tableId = table.get("id");
        Object tableEntityName = table.get("entity_name");
        Object connectId = table.get("connect_id");
        return new MetaDefinitionBundle(
                toTableList(tableRows),
                toColumnList(dao.getJdbcTemplate().queryForList(String.format(SQL_COLUMN_LIST_BY_TABLE + " and table_id='%s'", tableId))),
                toViewList(dao.getJdbcTemplate().queryForList(String.format(SQL_VIEW_LIST_BY_TABLE + " and entity_name='%s' and connect_id='%s'", tableEntityName, connectId))),
                toCheckList(dao.getJdbcTemplate().queryForList(String.format(SQL_CHECK_LIST_BY_TABLE + " and table_id='%s'", tableId))),
                toForeignList(dao.getJdbcTemplate().queryForList(String.format(SQL_FOREIGN_LIST_BY_TABLE + " and main_table='%s'", table.get("table_name"))))
        );
    }

    @Override
    public MetaDefinitionBundle loadByViewName(String viewName) {
        String viewListSql = SQL_VIEW_LIST_BY_TABLE;
        if (viewName != null && !viewName.isEmpty()) {
            viewListSql = String.format(SQL_VIEW_LIST_BY_TABLE + " and view_name='%s'", viewName);
        }
        return new MetaDefinitionBundle(
                List.of(),
                List.of(),
                toViewList(dao.getJdbcTemplate().queryForList(viewListSql)),
                List.of(),
                List.of()
        );
    }

    private static List<TableMeta> toTableList(List<Map<String, Object>> rows) {
        return rows.stream().map(TableMeta::new).collect(Collectors.toList());
    }

    private static List<ColumnMeta> toColumnList(List<Map<String, Object>> rows) {
        return rows.stream().map(ColumnMeta::new).collect(Collectors.toList());
    }

    private static List<TableView> toViewList(List<Map<String, Object>> rows) {
        return rows.stream().map(TableView::new).collect(Collectors.toList());
    }

    private static List<TableCheck> toCheckList(List<Map<String, Object>> rows) {
        return rows.stream().map(TableCheck::new).collect(Collectors.toList());
    }

    private static List<TableForeign> toForeignList(List<Map<String, Object>> rows) {
        return rows.stream().map(TableForeign::new).collect(Collectors.toList());
    }
}