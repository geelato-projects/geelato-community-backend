package cn.geelato.core.mql.summary;

import cn.geelato.core.mql.command.CommandValidator;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MQL 聚合函数白名单与 SQL 片段渲染，供 @summary metrics、@fs 聚合表达式、@having 共用。
 */
public final class MqlAggregateFunctions {

    /** `fn(field) [alias]`，field 限标识符或 * */
    private static final Pattern METRIC_PATTERN = Pattern.compile("^(\\w+)\\(\\s*([\\w*]+)\\s*\\)(?:\\s+(\\w+))?$");
    /** @fs 聚合写法：`字段|聚合函数 [别名]` */
    private static final Pattern FS_AGGREGATE_PATTERN = Pattern.compile("^(\\w+)\\|(\\w+)(?:\\s+(\\w+))?$");
    /** having 条件：`fn(field) op 数字` */
    private static final Pattern HAVING_CONDITION_PATTERN =
            Pattern.compile("^(sum|avg|count|min|max)\\s*\\(\\s*(\\w+)\\s*\\)\\s*(>=|<=|!=|=|>|<)\\s*(-?\\d+(?:\\.\\d+)?)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HAVING_CONNECTOR_PATTERN = Pattern.compile("(?i)\\b(and|or)\\b");

    private static final Set<String> NAMES = Set.of("sum", "avg", "count", "min", "max");

    private MqlAggregateFunctions() {
    }

    /** 匹配 `fn(field) [alias]`；不匹配返回 null */
    public static Matcher matchMetric(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = METRIC_PATTERN.matcher(text.trim());
        return matcher.matches() ? matcher : null;
    }

    /** 匹配 @fs 聚合写法 `字段|聚合函数 [别名]`（group1=字段, group2=函数, group3=别名可空）；不匹配返回 null */
    public static Matcher matchFsAggregate(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = FS_AGGREGATE_PATTERN.matcher(text.trim());
        return matcher.matches() ? matcher : null;
    }

    public static boolean isSupported(String fn) {
        return fn != null && NAMES.contains(fn.toLowerCase());
    }

    public static String render(String fn, String column) {
        String name = fn == null ? "" : fn.toLowerCase();
        if ("sum".equals(name)) {
            return "SUM(" + column + ")";
        }
        if ("avg".equals(name)) {
            return "ROUND(AVG(" + column + "), 2)";
        }
        if ("count".equals(name)) {
            return "COUNT(" + column + ")";
        }
        if ("min".equals(name)) {
            return "MIN(" + column + ")";
        }
        if ("max".equals(name)) {
            return "MAX(" + column + ")";
        }
        throw new IllegalArgumentException("不支持的聚合函数: " + fn);
    }

    /**
     * 解析并翻译 having 表达式（如 {@code sum(amount) > 100 and count(id) >= 2}）：
     * 字段翻译为列名，函数限白名单，操作数限数字字面量；任一段非法即报校验错并返回 null。
     */
    public static String renderHaving(String expression, CommandValidator validator, String keyword) {
        if (expression == null || expression.isBlank()) {
            validator.appendMessage("[" + keyword + "]不能为空；");
            return null;
        }
        Matcher connector = HAVING_CONNECTOR_PATTERN.matcher(expression);
        java.util.List<String> segments = new java.util.ArrayList<>();
        java.util.List<String> connectors = new java.util.ArrayList<>();
        int start = 0;
        while (connector.find()) {
            segments.add(expression.substring(start, connector.start()));
            connectors.add(connector.group(1).toLowerCase());
            start = connector.end();
        }
        segments.add(expression.substring(start));
        if (segments.size() != connectors.size() + 1) {
            validator.appendMessage("[" + keyword + "]表达式格式有误；");
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.size(); i++) {
            Matcher condition = HAVING_CONDITION_PATTERN.matcher(segments.get(i).trim());
            if (!condition.matches()) {
                validator.appendMessage("[" + keyword + "]条件格式有误（应为 聚合函数(字段) 比较符 数字）：" + segments.get(i).trim() + "；");
                return null;
            }
            String fn = condition.group(1).toLowerCase();
            if (!isSupported(fn)) {
                validator.appendMessage("[" + keyword + "]不支持的聚合函数：" + fn + "；");
                return null;
            }
            String field = condition.group(2);
            validator.validateField(field, keyword);
            if (!validator.isSuccess()) {
                return null;
            }
            String column = validator.getColumnName(field);
            if (i > 0) {
                sb.append(" ").append(connectors.get(i - 1)).append(" ");
            }
            sb.append(render(fn, column)).append(" ").append(condition.group(3)).append(" ").append(condition.group(4));
        }
        return sb.toString();
    }
}
