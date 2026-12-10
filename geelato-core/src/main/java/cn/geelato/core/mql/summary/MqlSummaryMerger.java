package cn.geelato.core.mql.summary;

import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.QuerySummarySpec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 将 @summary 的小计/合计结果行按组序归并进明细行（混排 data）。
 * 明细行不带 __rowType（缺省即明细）；小计行 __rowType=subtotal、合计行 __rowType=total；
 * 每个分组列在自己的响应键上携带组值（与明细行同键同列），多字段分组按复合组值判定边界。
 */
public final class MqlSummaryMerger {

    /** 多列复合组值分隔符（控制字符，业务值中不会出现） */
    private static final String GROUP_KEY_SEPARATOR = String.valueOf((char) 1);

    private MqlSummaryMerger() {
    }

    /** 各分组列的响应键：@fs 含 "*" 时为列名；@fs 别名优先，其次字段名；顺序与分组列一致 */
    public static List<String> resolveGroupKeys(QueryCommand command, QuerySummarySpec spec) {
        String[] fields = command.getFields();
        List<String> groupFields = splitGroupFields(spec.getGroupBy());
        boolean wildcard = fields != null && Arrays.asList(fields).contains("*");
        List<String> keys = new ArrayList<>();
        if (wildcard) {
            keys.addAll(spec.getGroupColumns() != null ? spec.getGroupColumns() : groupFields);
            return keys;
        }
        for (String groupField : groupFields) {
            Object alias = command.getAlias() != null ? command.getAlias().get(groupField) : null;
            keys.add(alias != null ? alias.toString() : groupField);
        }
        return keys;
    }

    /** 分组字段串拆分（逗号分隔，去空白） */
    public static List<String> splitGroupFields(String groupBy) {
        List<String> result = new ArrayList<>();
        if (groupBy != null) {
            for (String part : groupBy.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
        }
        return result;
    }

    public static List<Map<String, Object>> merge(QueryCommand command, List<Map<String, Object>> details,
                                                  List<Map<String, Object>> subtotals, Map<String, Object> total) {
        QuerySummarySpec spec = command.getSummarySpec();
        if (spec == null) {
            return details;
        }
        List<String> groupKeys = resolveGroupKeys(command, spec);
        Map<String, Map<String, Object>> subtotalByGroup = new HashMap<>();
        if (subtotals != null) {
            for (Map<String, Object> row : subtotals) {
                String key = compositeKey(row, groupKeys);
                if (!key.isEmpty()) {
                    subtotalByGroup.put(key, row);
                }
            }
        }
        List<Map<String, Object>> merged = new ArrayList<>();
        String current = null;
        for (Map<String, Object> detail : details) {
            String valueKey = compositeKey(detail, groupKeys);
            if (current != null && !Objects.equals(current, valueKey)) {
                appendSubtotal(merged, subtotalByGroup.get(current));
            }
            merged.add(detail);
            current = valueKey;
        }
        if (current != null) {
            appendSubtotal(merged, subtotalByGroup.get(current));
        }
        if (total != null && !total.isEmpty()) {
            Map<String, Object> row = new LinkedHashMap<>(total);
            row.put("__rowType", "total");
            merged.add(row);
        }
        return merged;
    }

    private static void appendSubtotal(List<Map<String, Object>> merged, Map<String, Object> subtotal) {
        if (subtotal == null) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>(subtotal);
        row.put("__rowType", "subtotal");
        merged.add(row);
    }

    /** 多列复合组值：各分组列响应键的值按序连接 */
    private static String compositeKey(Map<String, Object> row, List<String> groupKeys) {
        StringBuilder sb = new StringBuilder();
        for (String key : groupKeys) {
            sb.append(String.valueOf(row.get(key))).append(GROUP_KEY_SEPARATOR);
        }
        return sb.toString();
    }
}
