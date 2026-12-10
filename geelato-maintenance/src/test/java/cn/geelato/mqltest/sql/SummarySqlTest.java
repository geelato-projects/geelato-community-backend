package cn.geelato.mqltest.sql;

import cn.geelato.core.GlobalContext;
import cn.geelato.core.mql.execute.BoundPageSql;
import cn.geelato.mqltest.support.MqlTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static cn.geelato.mqltest.support.MqlSqlAssertions.assertParams;
import static cn.geelato.mqltest.support.MqlSqlAssertions.assertSqlContains;
import static cn.geelato.mqltest.support.MqlSqlAssertions.assertSqlNotContains;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 第 2 层：SQL 生成层 —— @summary 小计/合计 SQL 测试。
 * <p>
 * 契约：三条 SQL（明细/小计/合计）共用 FROM 与 WHERE；小计带 group by + order by 组列；
 * 指标缺省响应键跟随 @fs 键（别名优先，其次字段名）；合计 SQL 无 group by；
 * 明细 SQL 由 MqlQueryProcessor 强制按分组列有序（归并算法依赖组连续）。
 */
@DisplayName("@summary 聚合 SQL 生成")
class SummarySqlTest extends MqlTestSupport {

    @BeforeEach
    void setUp() {
        GlobalContext.setMqlAggregateOption(true);
    }

    @AfterEach
    void tearDown() {
        GlobalContext.setMqlAggregateOption(false);
    }

    private BoundPageSql page(String body) {
        return generatePageSql(parse("{\"mql_test_order\":" + body + "}"));
    }

    private BoundPageSql processorPage(String body) {
        getEntityMetaWithMySqlType("mql_test_order");
        return cn.geelato.core.mql.MqlQueryProcessor.getInstance().process("{\"mql_test_order\":" + body + "}").getBoundPageSql();
    }

    @Test
    @DisplayName("小计 SQL：分组列/指标/缺省别名/group by/order by")
    void summarySqlStructure() {
        BoundPageSql bps = page("{\"@fs\":\"status,amount\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"count(*) groupCount, sum(amount)\",\"total\":true}}");
        String sql = bps.getSummarySql().getSql();
        assertSqlContains("COUNT(*) `groupCount`", sql);
        assertSqlContains("SUM(amount) `amount`", sql);
        assertSqlContains("group by status", sql);
        assertSqlContains("order by status", sql);
        assertSqlContains("`status`", sql);
    }

    @Test
    @DisplayName("多字段分组：group by/order by 双列 + 双响应键")
    void multiGroupColumns() {
        BoundPageSql bps = page("{\"@fs\":\"status,userId,amount\",\"@summary\":{\"groupBy\":\"status,userId\",\"metrics\":\"count(*) c, sum(amount)\"}}");
        String sql = bps.getSummarySql().getSql();
        assertSqlContains("group by status, user_id", sql);
        assertSqlContains("order by status, user_id", sql);
        assertSqlContains("`status`", sql);
        assertSqlContains("`userId`", sql);
    }

    @Test
    @DisplayName("小计 SQL 与主查询共用 WHERE（内联过滤带入）")
    void summarySharesWhere() {
        BoundPageSql bps = page("{\"@fs\":\"status,amount\",\"status|eq\":\"done\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"sum(amount)\"}}");
        String sql = bps.getSummarySql().getSql();
        assertSqlContains("where", sql);
        assertSqlContains("status", sql);
        assertParams(new Object[]{"done"}, bps.getSummarySql());
    }

    @Test
    @DisplayName("合计 SQL：无 group by")
    void summaryTotalSql() {
        BoundPageSql bps = page("{\"@fs\":\"status,amount\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"count(*) groupCount, sum(amount)\",\"total\":true}}");
        assertSqlContains("COUNT(*) `groupCount`", bps.getSummaryTotalSql());
        assertSqlNotContains("group by", bps.getSummaryTotalSql());
    }

    @Test
    @DisplayName("total=false 不生成合计 SQL")
    void noTotal() {
        BoundPageSql bps = page("{\"@fs\":\"status,amount\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"sum(amount)\",\"total\":false}}");
        assertNull(bps.getSummaryTotalSql());
    }

    @Test
    @DisplayName("指标缺省键跟随 @fs 别名")
    void defaultKeyFollowsFsAlias() {
        BoundPageSql bps = page("{\"@fs\":\"status st, amount\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"sum(amount)\"}}");
        assertSqlContains("`st`", bps.getSummarySql().getSql());
    }

    @Test
    @DisplayName("avg 渲染为 ROUND(AVG(col), 2)")
    void avgRounded() {
        BoundPageSql bps = page("{\"@fs\":\"status,amount\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"avg(amount)\"}}");
        assertSqlContains("ROUND(AVG(amount), 2)", bps.getSummarySql().getSql());
    }

    @Test
    @DisplayName("响应键重复构建期硬失败")
    void duplicateKeyFails() {
        assertThrows(IllegalArgumentException.class,
                () -> page("{\"@fs\":\"status,amount\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"sum(amount) status\"}}"));
    }

    @Test
    @DisplayName("明细 SQL 自动追加分组列排序（经 MqlQueryProcessor）")
    void detailOrderedByGroupColumn() {
        BoundPageSql bps = processorPage("{\"@fs\":\"status,amount\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"count(*) c\"}}");
        assertSqlContains("order by `status` asc", bps.getBoundSql().getSql());
    }

    @Test
    @DisplayName("明细 SQL 的 @order 首字段为分组列时合法")
    void detailOrderWithGroupFirst() {
        BoundPageSql bps = processorPage("{\"@fs\":\"status,amount\",\"@order\":\"status|-,amount|+\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"count(*) c\"}}");
        assertSqlContains("order by", bps.getBoundSql().getSql());
    }

    @Test
    @DisplayName("明细 SQL 的 @order 首字段非分组列报错")
    void detailOrderGroupNotFirst() {
        getEntityMetaWithMySqlType("mql_test_order");
        assertThrows(IllegalArgumentException.class,
                () -> cn.geelato.core.mql.MqlQueryProcessor.getInstance().process(
                        "{\"mql_test_order\":{\"@fs\":\"status,amount\",\"@order\":\"amount|+\",\"@summary\":{\"groupBy\":\"status\",\"metrics\":\"count(*) c\"}}}"));
    }
}
