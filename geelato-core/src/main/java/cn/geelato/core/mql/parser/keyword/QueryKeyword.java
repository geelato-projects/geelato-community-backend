package cn.geelato.core.mql.parser.keyword;

import cn.geelato.core.GlobalContext;
import cn.geelato.core.mql.command.BaseCommand;
import cn.geelato.core.mql.command.CommandValidator;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.QuerySelectExpr;
import cn.geelato.core.mql.command.QuerySummarySpec;
import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.core.mql.parser.JsonTextQueryParser;
import cn.geelato.core.mql.summary.MqlAggregateFunctions;
import cn.geelato.core.meta.model.parser.FunctionParser;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
@SuppressWarnings("rawtypes")
public enum QueryKeyword implements KeyWordHandler {
    FIELDS("@fs") {
        @Override
        public void handle(JSONObject jo, String key, String value, BaseCommand command, CommandValidator validator, FilterGroup fg, String entityName) {
            String[] segments = value.split(",(?![^()]*\\))");
            List<String> fieldNames = new ArrayList<>();
            List<String> foreigns = new ArrayList<>();
            boolean hasAggregate = false;
            java.util.regex.Pattern refPattern = java.util.regex.Pattern.compile("^ref\\(\\s*([A-Za-z_]\\w*(?:\\s*->\\s*[A-Za-z_]\\w*)?)\\s*\\)\\s+(\\S+)$");
            for (int i = 0; i < segments.length; i++) {
                java.util.regex.Matcher aggregate = MqlAggregateFunctions.matchFsAggregate(segments[i]);
                if (aggregate != null && GlobalContext.getMqlAggregateOption()) {
                    if (!(command instanceof QueryCommand qc)) {
                        validator.appendMessage("[@fs]聚合函数仅查询支持；");
                        continue;
                    }
                    String field = aggregate.group(1);
                    String fn = aggregate.group(2).toLowerCase();
                    String alias = aggregate.group(3);
                    if ("*".equals(field)) {
                        if (!"count".equals(fn)) {
                            validator.appendMessage("[@fs]通配仅支持count(*)；");
                            continue;
                        }
                        if (!StringUtils.hasText(alias)) {
                            validator.appendMessage("[@fs]count(*)必须带别名；");
                            continue;
                        }
                        hasAggregate = true;
                        qc.getSelectExprs().add(new QuerySelectExpr("COUNT(*)", alias));
                    } else {
                        if (!MqlAggregateFunctions.isSupported(fn)) {
                            validator.appendMessage("[@fs]不支持的聚合函数：" + fn + "；");
                            continue;
                        }
                        validator.validateField(field, key);
                        hasAggregate = true;
                        qc.getSelectExprs().add(new QuerySelectExpr(MqlAggregateFunctions.render(fn, validator.getColumnName(field)), alias != null ? alias : field));
                    }
                } else if (FunctionParser.isFunction(segments[i])) {
                    fieldNames.add(segments[i]);
                } else {
                    String seg = segments[i].trim();
                    java.util.regex.Matcher m = refPattern.matcher(seg);
                    if (m.matches()) {
                        String foreignField = m.group(1).trim();
                        String alias = m.group(2).trim();
                        validator.validateField("ref(" + foreignField + ")", key);
                        fieldNames.add(foreignField);
                        foreigns.add(foreignField);
                        if (command instanceof QueryCommand qc) {
                            qc.getAlias().put(foreignField, alias);
                        }
                    } else {
                        String[] ary = seg.split("\\s+");
                        if (ary.length == 1) {
                            validator.validateField(ary[0], key);
                            fieldNames.add(ary[0]);
                        } else if (ary.length == 2) {
                            validator.validateField(ary[0], key);
                            fieldNames.add(ary[0]);
                            if (command instanceof QueryCommand qc) {
                                qc.getAlias().put(ary[0], ary[1]);
                            }
                        } else {
                            validator.appendMessage(key);
                            validator.appendMessage("的值格式有误，正确如：name userName,age,sex，其中userName为重命名。");
                        }
                    }
                }
            }
            command.setFields(fieldNames.toArray(new String[0]));
            if (command instanceof QueryCommand qc && !foreigns.isEmpty()) {
                qc.setForeignFields(foreigns.toArray(new String[0]));
            }
        }
    },
    ORDER("@order") {
        @Override
        public void handle(JSONObject jo, String key, String value, BaseCommand command, CommandValidator validator, FilterGroup fg, String entityName) {
            String[] segments = value.split(",(?![^()]*\\))");
            StringBuilder sb = new StringBuilder();
            for (String order : segments) {
                String[] splitCharacters = order.split("\\|");
                if (splitCharacters.length == 2 && JsonTextQueryParser.orderMap.containsKey(splitCharacters[1])) {
                    validator.validateField(splitCharacters[0], key);
                    sb.append(sb.isEmpty() ? "" : ",");
                    sb.append(validator.getColumnName(splitCharacters[0]));
                    sb.append(" ");
                    sb.append(JsonTextQueryParser.orderMap.get(splitCharacters[1]));
                } else {
                    validator.appendMessage(key);
                    validator.appendMessage("的值格式有误，正确如：age|+,name|-。");
                }
            }
            if (!sb.isEmpty()) {
                if (command instanceof QueryCommand qc) {
                    qc.setOrderBy(sb.toString());
                }
            }
        }
    },
    GROUP("@group") {
        @Override
        public void handle(JSONObject jo, String key, String value, BaseCommand command, CommandValidator validator, FilterGroup fg, String entityName) {
            String[] segments = value.split(",(?![^()]*\\))");
            validator.validateField(segments, key);
            if (command instanceof QueryCommand qc) {
                StringBuilder gb = new StringBuilder();
                for (String segment : segments) {
                    gb.append(gb.isEmpty() ? "" : ",");
                    gb.append(validator.getColumnName(segment.trim()));
                }
                qc.setGroupBy(gb.toString());
            }
        }
    },
    BRACKETS("@b") {
        @Override
        public void handle(JSONObject jo, String key, String value, BaseCommand command, CommandValidator validator, FilterGroup fg, String entityName) {
            List<FilterGroup> childFilterGroup = parseKWBrackets(validator, jo,key);
            fg.setChildFilterGroup(childFilterGroup);
        }
    },
    PAGE("@p") {
        @Override
        public void handle(JSONObject jo, String key, String value, BaseCommand command, CommandValidator validator, FilterGroup fg, String entityName) {
            if (command instanceof QueryCommand qc) {
                qc.setQueryForList(true);
            }
            String[] page = value.split("[ ]*,[ ]*");
            boolean isSuccess = true;
            if (page.length == 2 && org.apache.commons.lang3.StringUtils.isNumeric(page[0]) && org.apache.commons.lang3.StringUtils.isNumeric(page[1])) {
                if (command instanceof QueryCommand qc) {
                    qc.setPageNum(Integer.parseInt(page[0]));
                    qc.setPageSize(Integer.parseInt(page[1]));
                    if (qc.getPageNum() <= 0 || qc.getPageSize() <= 0) {
                        isSuccess = false;
                    }
                } else {
                    isSuccess = false;
                }
            } else {
                isSuccess = false;
            }
            if (!isSuccess) {
                validator.appendMessage("[");
                validator.appendMessage(key);
                validator.appendMessage("]格式有误，正确格式为“第几页，每页记录数”，从第1页开始，如：1,10；");
            }
        }
    },
    SUMMARY("@summary") {
        @Override
        public void handle(JSONObject jo, String key, String value, BaseCommand command, CommandValidator validator, FilterGroup fg, String entityName) {
            if (!GlobalContext.getMqlAggregateOption()) {
                validator.appendMessage("[@summary]未开启(geelato.mql.aggregate.enabled=false)；");
                return;
            }
            if (!(command instanceof QueryCommand qc)) {
                validator.appendMessage("[@summary]仅查询支持；");
                return;
            }
            if (qc.isPagingQuery()) {
                validator.appendMessage("[@summary]与@p分页互斥，启用聚合时明细一次取全；");
                return;
            }
            if (qc.getSummarySpec() != null) {
                validator.appendMessage("[@summary]重复定义；");
                return;
            }
            JSONObject cfg = jo.getJSONObject(key);
            String groupBy = cfg.getString("groupBy");
            if (!StringUtils.hasText(groupBy)) {
                validator.appendMessage("[@summary]缺少groupBy；");
                return;
            }
            // 支持逗号分隔多字段分组：逐字段校验并翻译为列名
            List<String> groupFields = new ArrayList<>();
            for (String field : groupBy.split(",")) {
                String trimmed = field.trim();
                if (!trimmed.isEmpty()) {
                    validator.validateField(trimmed, key);
                    groupFields.add(trimmed);
                }
            }
            if (groupFields.isEmpty()) {
                validator.appendMessage("[@summary]缺少groupBy；");
                return;
            }
            String[] fields = qc.getFields();
            boolean groupSelected = fields == null;
            if (!groupSelected) {
                for (String field : fields) {
                    if ("*".equals(field) || groupFields.contains(field)) {
                        groupSelected = true;
                        break;
                    }
                }
            }
            if (!groupSelected) {
                validator.appendMessage("[@summary]groupBy字段必须包含在@fs中（明细行需携带组值）；");
                return;
            }
            QuerySummarySpec spec = new QuerySummarySpec();
            spec.setGroupBy(groupBy);
            List<String> groupColumns = new ArrayList<>();
            for (String field : groupFields) {
                groupColumns.add(validator.getColumnName(field));
            }
            spec.setGroupColumns(groupColumns);
            Boolean withTotal = cfg.getBoolean("total");
            spec.setWithTotal(withTotal == null || withTotal);
            String metricsText = cfg.getString("metrics");
            if (!StringUtils.hasText(metricsText)) {
                validator.appendMessage("[@summary]缺少metrics；");
                return;
            }
            Set<String> explicitKeys = new HashSet<>();
            for (String item : metricsText.split(",(?![^()]*\\))")) {
                java.util.regex.Matcher m = MqlAggregateFunctions.matchMetric(item);
                if (m == null) {
                    validator.appendMessage("[@summary]metrics格式有误（应为 fn(字段) [别名]）：");
                    validator.appendMessage(item.trim());
                    validator.appendMessage("；");
                    continue;
                }
                String fn = m.group(1).toLowerCase();
                String field = m.group(2);
                String alias = m.group(3);
                if ("*".equals(field)) {
                    if (!"count".equals(fn)) {
                        validator.appendMessage("[@summary]通配仅支持count(*)；");
                        continue;
                    }
                    if (!StringUtils.hasText(alias)) {
                        validator.appendMessage("[@summary]count(*)必须带别名；");
                        continue;
                    }
                } else {
                    if (!MqlAggregateFunctions.isSupported(fn)) {
                        validator.appendMessage("[@summary]不支持的聚合函数：" + fn + "；");
                        continue;
                    }
                    validator.validateField(field, key);
                }
                if (StringUtils.hasText(alias) && !explicitKeys.add(alias)) {
                    validator.appendMessage("[@summary]metrics别名重复：");
                    validator.appendMessage(alias);
                    validator.appendMessage("；");
                    continue;
                }
                QuerySummarySpec.SummaryMetric metric = new QuerySummarySpec.SummaryMetric();
                metric.setFn(fn);
                metric.setField(field);
                metric.setExplicitAlias(StringUtils.hasText(alias) ? alias : null);
                spec.getMetrics().add(metric);
            }
            qc.setSummarySpec(spec);
        }
    },
    HAVING("@having") {
        @Override
        public void handle(JSONObject jo, String key, String value, BaseCommand command, CommandValidator validator, FilterGroup fg, String entityName) {
            if (!GlobalContext.getMqlAggregateOption()) {
                validator.appendMessage("[@having]未开启(geelato.mql.aggregate.enabled=false)；");
                return;
            }
            if (!(command instanceof QueryCommand qc)) {
                validator.appendMessage("[@having]仅查询支持；");
                return;
            }
            String havingSql = MqlAggregateFunctions.renderHaving(value, validator, key);
            if (havingSql != null) {
                qc.setHavingSql(havingSql);
            }
        }
    };

    private final String key;

    QueryKeyword(String key) {
        this.key = key;
    }

    public static QueryKeyword fromKey(String key) {
        for (QueryKeyword k : values()) {
            if (k.key.equals(key)) {
                return k;
            }
        }
        return null;
    }


    private static List<FilterGroup> parseKWBrackets(CommandValidator validator, JSONObject jo, String kw) {
        JSONArray bracketsJa = jo.getJSONArray(kw);
        List<FilterGroup> childFilterGroup = new ArrayList<>();
        if (bracketsJa != null) {
            bracketsJa.forEach(k -> {
                JSONObject bracket = (JSONObject) k;
                FilterGroup filterGroup = parseKWBracket(validator, bracket, kw);
                childFilterGroup.add(filterGroup);
            });
        }
        return childFilterGroup;
    }

    private static FilterGroup parseKWBracket(CommandValidator validator, JSONObject bracket, String kw) {
        JSONArray ja = null;
        String currentLogic = "or";
        if (bracket.get("or") != null) {
            ja = (JSONArray) bracket.get("or");
        } else if (bracket.get("and") != null) {
            ja = (JSONArray) bracket.get("and");
            currentLogic = "and";
        }
        FilterGroup filterGroup = new FilterGroup(FilterGroup.Logic.fromString(currentLogic));
        List<FilterGroup> childFilterGroup = new ArrayList<>();
        if (ja != null) {
            for (Object o : ja) {
                JSONObject jsonObject = (JSONObject) o;
                jsonObject.keySet().forEach(x -> {
                    if ("and".equals(x) || "or".equals(x)) {
                        FilterGroup andChildGroup = parseKWBracket(validator, jsonObject, kw);
                        childFilterGroup.add(andChildGroup);
                    } else {
                        String[] ary = x.split("\\|");
                        String field = ary[0];
                        if (!FunctionParser.isFunction(field)) {
                            validator.validateField(field, "where");
                        }
                        if (ary.length == 1) {
                            filterGroup.addFilter(field, FilterGroup.Operator.eq, jsonObject.getString(x));
                        } else if (ary.length == 2) {
                            String fn = ary[1];
                            if (!FilterGroup.Operator.contains(fn)) {
                                validator.appendMessage(String.format("[%s]不支持%s,只支持%s", kw, fn, FilterGroup.Operator.getOperatorStrings()));
                            } else {
                                FilterGroup.Operator operator = FilterGroup.Operator.fromString(fn);
                                filterGroup.addFilter(field, operator, jsonObject.getString(x));
                            }
                        } else {
                            throw new cn.geelato.core.mql.parser.JsonParseException();
                        }
                    }
                });
            }
        }
        filterGroup.setChildFilterGroup(childFilterGroup);
        return filterGroup;
    }
}
