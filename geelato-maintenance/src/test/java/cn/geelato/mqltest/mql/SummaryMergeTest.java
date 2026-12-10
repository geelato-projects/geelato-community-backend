package cn.geelato.mqltest.mql;

import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.QuerySummarySpec;
import cn.geelato.core.mql.summary.MqlSummaryMerger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @summary 归并算法单测（纯内存，无容器）：组尾插小计、末尾插合计、
 * 明细行无 __rowType、total 保持明细总数语义由调用方保证。
 */
@DisplayName("@summary 归并算法")
class SummaryMergeTest {

    private QueryCommand command() {
        QueryCommand cmd = new QueryCommand();
        cmd.setEntityName("mql_test_order");
        cmd.setFields(new String[]{"workNo", "company", "amount"});
        QuerySummarySpec spec = new QuerySummarySpec();
        spec.setGroupBy("company");
        spec.setGroupColumns(List.of("company"));
        cmd.setSummarySpec(spec);
        return cmd;
    }

    private Map<String, Object> detail(String workNo, String company, int amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("workNo", workNo);
        row.put("company", company);
        row.put("amount", amount);
        return row;
    }

    private Map<String, Object> detail(String workNo, String company, String status, int amount) {
        Map<String, Object> row = detail(workNo, company, amount);
        row.put("status", status);
        return row;
    }

    private Map<String, Object> subtotal(String company, int groupCount, int amountSum) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("company", company);
        row.put("groupCount", groupCount);
        row.put("amount", amountSum);
        return row;
    }

    @Test
    @DisplayName("组尾插小计、末尾插合计")
    void mergeInterleavesSubtotalsAndAppendsTotal() {
        List<Map<String, Object>> details = new ArrayList<>();
        details.add(detail("d1", "A", 100));
        details.add(detail("d2", "A", 200));
        details.add(detail("d3", "B", 300));
        List<Map<String, Object>> subtotals = List.of(subtotal("A", 2, 300), subtotal("B", 1, 300));
        Map<String, Object> total = new LinkedHashMap<>();
        total.put("groupCount", 3);
        total.put("amount", 600);

        List<Map<String, Object>> merged = MqlSummaryMerger.merge(command(), details, subtotals, total);

        assertEquals(6, merged.size());
        assertEquals("d1", merged.get(0).get("workNo"));
        assertNull(merged.get(0).get("__rowType"));
        assertEquals("subtotal", merged.get(2).get("__rowType"));
        assertEquals("A", merged.get(2).get("company"));
        assertEquals(300, merged.get(2).get("amount"));
        assertEquals("d3", merged.get(3).get("workNo"));
        assertEquals("B", merged.get(4).get("company"));
        assertEquals("total", merged.get(5).get("__rowType"));
        assertFalse(merged.get(5).containsKey("company"));
    }

    @Test
    @DisplayName("withTotal=false 不追加合计行")
    void noTotalRow() {
        List<Map<String, Object>> details = List.of(detail("d1", "A", 100));
        List<Map<String, Object>> merged = MqlSummaryMerger.merge(command(), details, List.of(subtotal("A", 1, 100)), null);
        assertEquals(2, merged.size());
        assertEquals("subtotal", merged.get(1).get("__rowType"));
    }

    @Test
    @DisplayName("无 summarySpec 时原样返回明细")
    void noSpecPassthrough() {
        QueryCommand cmd = new QueryCommand();
        List<Map<String, Object>> details = List.of(detail("d1", "A", 100));
        assertSame(details, MqlSummaryMerger.merge(cmd, details, List.of(), null));
    }

    @Test
    @DisplayName("@fs 别名时组值键跟随别名")
    void groupKeyFollowsAlias() {
        QueryCommand cmd = command();
        cmd.setAlias(new org.apache.commons.collections.map.HashedMap());
        cmd.getAlias().put("company", "corp");
        Map<String, Object> aliasedDetail = new LinkedHashMap<>();
        aliasedDetail.put("workNo", "d1");
        aliasedDetail.put("corp", "A");
        aliasedDetail.put("amount", 100);
        Map<String, Object> subtotalRow = new LinkedHashMap<>(subtotal("A", 1, 100));
        subtotalRow.remove("company");
        subtotalRow.put("corp", "A");
        List<Map<String, Object>> merged = MqlSummaryMerger.merge(cmd, List.of(aliasedDetail), List.of(subtotalRow), null);
        assertEquals("subtotal", merged.get(1).get("__rowType"));
        assertEquals("A", merged.get(1).get("corp"));
    }

    @Test
    @DisplayName("多字段分组：同公司不同状态视为不同组（复合组值边界）")
    void multiGroupFields() {
        QueryCommand cmd = command();
        cmd.getSummarySpec().setGroupBy("company,status");
        cmd.getSummarySpec().setGroupColumns(java.util.List.of("company", "status"));
        List<Map<String, Object>> details = List.of(
                detail("d1", "A", "pending", 100),
                detail("d2", "A", "pending", 200),
                detail("d3", "A", "done", 300));
        Map<String, Object> subPending = new LinkedHashMap<>();
        subPending.put("company", "A");
        subPending.put("status", "pending");
        subPending.put("groupCount", 2);
        subPending.put("amount", 300);
        Map<String, Object> subDone = new LinkedHashMap<>();
        subDone.put("company", "A");
        subDone.put("status", "done");
        subDone.put("groupCount", 1);
        subDone.put("amount", 300);
        Map<String, Object> total = new LinkedHashMap<>();
        total.put("groupCount", 3);
        total.put("amount", 600);

        List<Map<String, Object>> merged = MqlSummaryMerger.merge(cmd, details, List.of(subPending, subDone), total);

        assertEquals(6, merged.size());
        assertEquals("d2", merged.get(1).get("workNo"));
        assertEquals("subtotal", merged.get(2).get("__rowType"));
        assertEquals("pending", merged.get(2).get("status"));
        assertEquals(300, merged.get(2).get("amount"));
        assertEquals("d3", merged.get(3).get("workNo"));
        // 同公司但状态不同：归并边界正确落在状态变化处
        assertEquals("subtotal", merged.get(4).get("__rowType"));
        assertEquals("done", merged.get(4).get("status"));
        assertEquals("total", merged.get(5).get("__rowType"));
    }
}
