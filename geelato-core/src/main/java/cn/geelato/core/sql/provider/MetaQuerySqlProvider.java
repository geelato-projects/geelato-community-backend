package cn.geelato.core.sql.provider;

import cn.geelato.core.enums.ColumnEncryptedEnum;
import cn.geelato.core.enums.ViewTypeEnum;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.QueryJoin;
import cn.geelato.core.mql.command.QueryJoinCondition;
import cn.geelato.core.mql.command.QuerySelectExpr;
import cn.geelato.core.mql.command.QuerySummarySpec;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.core.mql.summary.MqlAggregateFunctions;
import cn.geelato.core.mql.summary.MqlSummaryMerger;
import cn.geelato.core.meta.model.entity.EntityMeta;
import cn.geelato.core.meta.model.entity.TableForeign;
import cn.geelato.core.meta.model.field.FieldMeta;
import cn.geelato.core.meta.model.field.FunctionFieldValue;
import cn.geelato.core.meta.model.parser.FunctionParser;
import cn.geelato.core.meta.model.view.ViewMeta;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ArrayUtils;
import org.springframework.util.StringUtils;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * @author geemeta
 */
@Slf4j
public class MetaQuerySqlProvider extends MetaBaseSqlProvider<QueryCommand> {
    @Override
    protected Object[] buildParams(QueryCommand command) {
        return buildWhereParams(command);
    }

    @Override
    protected int[] buildTypes(QueryCommand command) {
        return buildWhereTypes(command);
    }

    @Override
    protected String buildOneSql(QueryCommand command) {
        StringBuilder sb = new StringBuilder();
        EntityMeta md = getEntityMeta(command);
        String mainAlias = resolveMainAlias(md, command);
        md.setTableAlias(mainAlias);
        warmExtensionAliases(md);
        sb.append("select ");
        buildSelectFields(sb, md, command);
        sb.append(" from ");
        sb.append(buildFromSql(md, command));
        String fromAlias = resolveFromAlias(md, mainAlias);
        if (fromAlias != null) {
            sb.append(" ");
            sb.append(fromAlias);
        }
        buildJoins(sb, md, command);
        FilterGroup fg = command.getWhere();
        if (fg != null && fg.getFilters() != null && !fg.getFilters().isEmpty()) {
            sb.append(" where ");
            buildConditions(sb, md, fg);
        }
        if (command.getOriginalWhere() != null) {
            sb.append("  and  (");
            String ow = rewriteOriginalWhere(md, command.getOriginalWhere());
            if (!"1=1".equals(ow) && md.getTableAlias() != null) {
                ow = decorateOriginalWhere(md, ow);
            }
            sb.append(ow);
            sb.append("  )");
        }
        if (StringUtils.hasText(command.getGroupBy())) {
            sb.append(" group by ");
            String gb = command.getGroupBy();
            if (md.getTableAlias() != null) {
                gb = decorateOriginalWhere(md, gb);
            }
            sb.append(gb);
        }
        if (command.getHaving() != null) {
            sb.append(" having ");
            buildConditions(sb, md, command.getHaving());
        } else if (StringUtils.hasText(command.getHavingSql())) {
            sb.append(" having ");
            sb.append(command.getHavingSql());
        }
        if (StringUtils.hasText(command.getOrderBy())) {
            sb.append(" order by ");
            // 别名在加引用符之前注入，避免 decorateOriginalWhere 把别名包进反引号内部
            sb.append(resolveOrderBy(md, command.getOrderBy(), md.getTableAlias()));
        }
        if (command.isPagingQuery()) {
            sb.append(" limit ");
            sb.append(command.getPageSize());
            sb.append(" offset ");
            sb.append((command.getPageNum() - 1) * command.getPageSize());
        }
        return sb.toString();
    }

    /**
     * 构建统计数据查询的SQL语句。
     * <p>
     * 根据提供的查询命令（QueryCommand），构建一个用于统计数据的SQL查询语句。
     *
     * @param command 查询命令对象，包含查询所需的各种参数和条件
     * @return 构建好的SQL语句字符串
     */
    public String buildCountSql(QueryCommand command) {
        StringBuilder sb = new StringBuilder();
        EntityMeta md = getEntityMeta(command);
        String mainAlias = resolveMainAlias(md, command);
        md.setTableAlias(mainAlias);
        warmExtensionAliases(md);
        sb.append("select count(*) from (");
        sb.append("select ");
        buildSelectFields(sb, md, command);
        sb.append(" from ");
        sb.append(buildFromSql(md, command));
        String fromAlias = resolveFromAlias(md, mainAlias);
        if (fromAlias != null) {
            sb.append(" ");
            sb.append(fromAlias);
        }
        buildJoins(sb, md, command);
        // where
        FilterGroup fg = command.getWhere();
        if (fg != null && fg.getFilters() != null && !fg.getFilters().isEmpty()) {
            sb.append(" where ");
            buildConditions(sb, md, fg);
        }
        if (command.getOriginalWhere() != null) {
            sb.append("  and  (");
            String ow = rewriteOriginalWhere(md, command.getOriginalWhere());
            if (!"1=1".equals(ow) && md.getTableAlias() != null) {
                ow = decorateOriginalWhere(md, ow);
            }
            sb.append(ow);
            sb.append(" )");
        }
        // group by
        if (StringUtils.hasText(command.getGroupBy())) {
            sb.append(" group by ");
            String gb = command.getGroupBy();
            if (md.getTableAlias() != null) {
                gb = decorateOriginalWhere(md, gb);
            }
            sb.append(gb);
        }
        // having
        if (command.getHaving() != null) {
            sb.append(" having ");
            buildConditions(sb, md, command.getHaving());
        } else if (StringUtils.hasText(command.getHavingSql())) {
            sb.append(" having ");
            sb.append(command.getHavingSql());
        }
        sb.append(") t");
        return sb.toString();
    }

    /**
     * @summary 小计 SQL：分组列（支持多列）+ 聚合指标，与主查询共用 FROM/WHERE（含租户与数据权限注入、
     * 物化视图同一 FROM 分派），不带 limit 覆盖全量过滤结果；小计行以组序返回，由调用方归并进明细。
     * 分组列的响应键跟随 @fs 键（别名优先），指标缺省键同样跟随；键重复在构建期硬失败。
     */
    public BoundSql buildSummarySql(QueryCommand command) {
        QuerySummarySpec spec = command.getSummarySpec();
        if (spec == null || spec.getGroupColumns() == null || spec.getGroupColumns().isEmpty()) {
            return null;
        }
        EntityMeta md = getEntityMeta(command);
        String mainAlias = resolveMainAlias(md, command);
        md.setTableAlias(mainAlias);
        warmExtensionAliases(md);
        List<String> groupKeys = MqlSummaryMerger.resolveGroupKeys(command, spec);
        List<String> groupColumns = spec.getGroupColumns();
        StringBuilder sb = new StringBuilder();
        sb.append("select ");
        for (int i = 0; i < groupColumns.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            String column = groupColumns.get(i);
            tryAppendKeywords(sb, column);
            sb.append(" ");
            appendQuotedIdentifier(sb, md, groupKeys.get(i));
        }
        sb.append(", ");
        appendSummaryMetrics(sb, md, command, spec);
        sb.append(" from ");
        sb.append(buildFromSql(md, command));
        String fromAlias = resolveFromAlias(md, mainAlias);
        if (fromAlias != null) {
            sb.append(" ");
            sb.append(fromAlias);
        }
        buildJoins(sb, md, command);
        appendWhereClause(sb, md, command);
        sb.append(" group by ").append(decorateColumns(md, groupColumns));
        sb.append(" order by ").append(decorateColumns(md, groupColumns));
        return toBoundSql(sb.toString(), command);
    }

    /**
     * @summary 合计 SQL：与小计同口径但无 GROUP BY（COUNT(*) 即明细总数），withTotal=false 时不生成。
     */
    public BoundSql buildSummaryTotalSql(QueryCommand command) {
        QuerySummarySpec spec = command.getSummarySpec();
        if (spec == null || !spec.isWithTotal()) {
            return null;
        }
        EntityMeta md = getEntityMeta(command);
        String mainAlias = resolveMainAlias(md, command);
        md.setTableAlias(mainAlias);
        StringBuilder sb = new StringBuilder("select ");
        appendSummaryMetrics(sb, md, command, spec);
        sb.append(" from ");
        sb.append(buildFromSql(md, command));
        String fromAlias = resolveFromAlias(md, mainAlias);
        if (fromAlias != null) {
            sb.append(" ");
            sb.append(fromAlias);
        }
        buildJoins(sb, md, command);
        appendWhereClause(sb, md, command);
        return toBoundSql(sb.toString(), command);
    }

    private void appendSummaryMetrics(StringBuilder sb, EntityMeta md, QueryCommand command, QuerySummarySpec spec) {
        Set<String> keys = new HashSet<>(MqlSummaryMerger.resolveGroupKeys(command, spec));
        int index = 0;
        for (QuerySummarySpec.SummaryMetric metric : spec.getMetrics()) {
            if (index > 0) {
                sb.append(", ");
            }
            boolean wildcard = "*".equals(metric.getField());
            String column = wildcard ? "*" : translateColumnName(md, metric.getField());
            String expr = wildcard ? "COUNT(*)" : MqlAggregateFunctions.render(metric.getFn(), column);
            String alias = metric.getExplicitAlias() != null ? metric.getExplicitAlias() : defaultMetricKey(command, metric.getField());
            if (!keys.add(alias)) {
                throw new IllegalArgumentException(String.format("@summary 响应键重复：%s（与分组键或其它指标冲突），请显式指定别名", alias));
            }
            sb.append(expr).append(" ");
            appendQuotedIdentifier(sb, md, alias);
            index++;
        }
    }

    /** 多列逗号连接，逐列补表别名前缀 */
    private String decorateColumns(EntityMeta md, List<String> columns) {
        StringBuilder sb = new StringBuilder();
        for (String column : columns) {
            sb.append(sb.isEmpty() ? "" : ", ");
            sb.append(decorateOriginalWhere(md, column));
        }
        return sb.toString();
    }

    /** 指标缺省响应键：@fs 为该字段起了别名则跟随别名，否则为字段名（与明细行输出键一致） */
    private String defaultMetricKey(QueryCommand command, String field) {
        Object alias = command.getAlias() != null ? command.getAlias().get(field) : null;
        return alias != null ? alias.toString() : field;
    }

    private String translateColumnName(EntityMeta md, String field) {
        return md.containsField(field) ? md.getFieldMeta(field).getColumnName() : field;
    }

    private BoundSql toBoundSql(String sql, QueryCommand command) {
        BoundSql boundSql = new BoundSql();
        boundSql.setSql(sql);
        boundSql.setParams(buildWhereParams(command));
        boundSql.setTypes(buildWhereTypes(command));
        boundSql.setCommand(command);
        return boundSql;
    }

    private void appendWhereClause(StringBuilder sb, EntityMeta md, QueryCommand command) {
        FilterGroup fg = command.getWhere();
        if (fg != null && fg.getFilters() != null && !fg.getFilters().isEmpty()) {
            sb.append(" where ");
            buildConditions(sb, md, fg);
        }
        if (command.getOriginalWhere() != null) {
            sb.append("  and  (");
            String ow = rewriteOriginalWhere(md, command.getOriginalWhere());
            if (!"1=1".equals(ow) && md.getTableAlias() != null) {
                ow = decorateOriginalWhere(md, ow);
            }
            sb.append(ow);
            sb.append("  )");
        }
    }

    private void buildSelectFields(StringBuilder sb, EntityMeta md, QueryCommand command) {
        boolean hasFields = command.getFields() != null && command.getFields().length > 0;
        boolean hasExprs = command.getSelectExprs() != null && !command.getSelectExprs().isEmpty();
        List<EntityMeta> extensions = metaManager.getExtensionBindings(md.getEntityName());
        if (!hasFields && !hasExprs) {
            if (extensions.isEmpty()) {
                sb.append("*");
            } else {
                // 裸 * 在 JOIN 场景会带出扩展表同名列（id 等），有绑定时展开为主表全列+扩展列
                appendExtensionExpandedStar(sb, md, extensions);
            }
            return;
        } else if (hasFields && command.getFields().length == 1 && "*".equals(command.getFields()[0]) && !hasExprs) {
            if (extensions.isEmpty()) {
                sb.append("*");
            } else {
                appendExtensionExpandedStar(sb, md, extensions);
            }
            return;
        }

        if (hasFields) {
            for (String fieldName : command.getFields()) {
                if (ArrayUtils.contains(command.getIgnoreFields(), fieldName)) {
                    continue;
                }
                if (FunctionParser.isFunction(fieldName)) {
                    String afterRefaceExpression = FunctionParser.reconstruct(fieldName, md.getEntityName());
                    FunctionFieldValue ffv = new FunctionFieldValue(afterRefaceExpression);
                    String func = ffv.getMysqlFunction();
                    func = rewriteFunction(func, md, CustomFunctionRewrites.Context.SELECT);
                    func = qualifyFunction(func);
                    if (md.getTableAlias() != null) {
                        func = decorateExpressionWithAlias(md, func);
                    }
                    sb.append(func).append(" ");
                } else {
                    String mainField = fieldName;
                    String remoteField = null;
                    int arrowIdx = fieldName.indexOf("->");
                    if (arrowIdx >= 0) {
                        mainField = fieldName.substring(0, arrowIdx).trim();
                        remoteField = fieldName.substring(arrowIdx + 2).trim();
                    }
                    boolean requestForeign = false;
                    if (command.getForeignFields() != null) {
                        for (String ff : command.getForeignFields()) {
                            if (ff == null) continue;
                            if (ff.equals(fieldName)) {
                                requestForeign = true;
                                break;
                            }
                        }
                    }
                    if (requestForeign) {
                        TableForeign tf = findForeignByMainField(md, mainField);
                        if (tf != null) {
                            EntityMeta foreignEm = metaManager.getByEntityName(tf.getForeignTable());
                            String foreignAlias = buildTableAlias(foreignAliasKey(tf));
                            FieldMeta selectedFm = null;
                            if (StringUtils.hasText(remoteField)) {
                                if (foreignEm.containsField(remoteField)) {
                                    selectedFm = foreignEm.getFieldMeta(remoteField);
                                } else {
                                    try {
                                        FieldMeta byColumn = foreignEm.getFieldMetaByColumn(remoteField);
                                        if (byColumn != null) {
                                            selectedFm = byColumn;
                                        }
                                    } catch (Exception ignored) {}
                                }
                                if (selectedFm == null) {
                                    sb.append(foreignAlias);
                                    sb.append(".");
                                    tryAppendKeywords(sb, remoteField);
                                    sb.append(" ");
                                    Object aliasVal = command.getAlias().get(fieldName);
                                    String aliasName = aliasVal != null ? aliasVal.toString() : remoteField;
                                    appendQuotedIdentifier(sb, md, aliasName);
                                    sb.append(",");
                                    continue;
                                }
                            } else {
                                selectedFm = chooseDisplayField(foreignEm);
                            }
                            if (selectedFm != null) {
                                sb.append(foreignAlias);
                                sb.append(".");
                                tryAppendKeywords(sb, selectedFm.getColumnName());
                                sb.append(" ");
                                Object aliasVal = command.getAlias().get(fieldName);
                                String aliasName = aliasVal != null ? aliasVal.toString() : selectedFm.getFieldName();
                                appendQuotedIdentifier(sb, md, aliasName);
                                sb.append(",");
                                continue;
                            }
                        }
                        // 若未找到外键或展示字段，回退为主表字段输出
                    }
                    FieldMeta fm = md.containsField(fieldName) ? md.getFieldMeta(fieldName) : null;
                    if (fm != null) {
                        if (command.getAlias().containsKey(fieldName)) {
                            tryAppendKeywords(md, sb, fm);
                            sb.append(" ");
                            appendQuotedIdentifier(sb, md, command.getAlias().get(fieldName).toString());
                        } else {
                            if (fm.isEquals()) {
                                tryAppendKeywords(md, sb, fm);
                            } else {
                                tryAppendKeywords(md, sb, fm);
                                sb.append(" ");
                                appendQuotedIdentifier(sb, md, fm.getFieldName());
                            }
                        }
                    } else {
                        // 扩展模型字段：显式枚举的扩展字段按 扩展别名.列 输出；
                        // 主实体管辖字段（重名/关联列/扩展主键）回退主实体解析，避免输出键覆盖主表值
                        EntityMeta extEm = extensions.isEmpty() ? null
                                : metaManager.findExtensionEntity(md.getEntityName(), fieldName);
                        if (extEm != null && !isMainGovernedField(md, extEm, extEm.getFieldMeta(fieldName))) {
                            FieldMeta extFm = extEm.getFieldMeta(fieldName);
                            sb.append(extensionAlias(extEm));
                            sb.append(".");
                            this.tryAppendKeywords(sb, extFm.getColumnName());
                            if (!extFm.isEquals()) {
                                sb.append(" ");
                                appendQuotedIdentifier(sb, md, extFm.getFieldName());
                            }
                        } else {
                            sb.append(fieldName);
                            if (command.getAlias().containsKey(fieldName)) {
                                sb.append(" ");
                                appendQuotedIdentifier(sb, md, command.getAlias().get(fieldName).toString());
                            }
                        }
                    }
                }
                sb.append(",");
            }
            // fields 为主实体全字段缺省集（dao/fluent 链路默认传法）且有扩展绑定时，追加全部扩展输出列
            if (!extensions.isEmpty() && isFullDefaultFields(md, command.getFields())) {
                appendExtensionColumns(sb, md, extensions);
            }
        }
        if (hasExprs) {
            for (QuerySelectExpr selectExpr : command.getSelectExprs()) {
                sb.append(selectExpr.getExpression());
                if (StringUtils.hasText(selectExpr.getAlias())) {
                    sb.append(" ");
                    appendQuotedIdentifier(sb, md, selectExpr.getAlias());
                }
                sb.append(",");
            }
        }
        sb.deleteCharAt(sb.length() - 1);
    }

    private void buildJoins(StringBuilder sb, EntityMeta md, QueryCommand command) {
        buildForeignJoins(sb, md, command);
        buildCustomJoins(sb, md, command);
        buildExtensionJoins(sb, md);
    }

    /**
     * 扩展模型（@ExtensionOf）JOIN：有绑定时逐个 left join 扩展表，
     * 关联条件固定为 主表主键 = 扩展表关联列（1:1）。无绑定时零输出。
     */
    private void buildExtensionJoins(StringBuilder sb, EntityMeta md) {
        List<EntityMeta> extensions = metaManager.getExtensionBindings(md.getEntityName());
        if (extensions.isEmpty()) {
            return;
        }
        String mainAlias = md.getTableAlias() != null ? md.getTableAlias() : md.getTableName();
        for (EntityMeta ext : extensions) {
            String extAlias = extensionAlias(ext);
            sb.append(" left join ");
            sb.append(ext.getTableName());
            sb.append(" ");
            sb.append(extAlias);
            sb.append(" on ");
            sb.append(mainAlias);
            sb.append(".");
            appendQuotedIdentifier(sb, md, md.getId().getColumnName());
            sb.append("=");
            sb.append(extAlias);
            sb.append(".");
            appendQuotedIdentifier(sb, ext, ext.getExtensionJoinColumn());
        }
    }

    /**
     * 扩展模型字段的列引用输出（WHERE 条件等）：fm 不属于主实体（引用不等）时
     * 查扩展绑定，输出扩展表别名前缀。基类实现不变，写路径 provider 不受影响。
     */
    @Override
    protected void tryAppendKeywords(EntityMeta em, StringBuilder sb, FieldMeta fm) {
        if (fm != null && em.getFieldMeta(fm.getFieldName()) != fm) {
            EntityMeta extEm = metaManager.findExtensionEntity(em.getEntityName(), fm.getFieldName());
            if (extEm != null) {
                sb.append(extensionAlias(extEm));
                sb.append(".");
                this.tryAppendKeywords(sb, fm.getColumnName());
                return;
            }
        }
        super.tryAppendKeywords(em, sb, fm);
    }

    /** 按绑定注册序预热扩展 JOIN 别名，保证 SELECT/WHERE/ORDER 各处取到一致别名 */
    private void warmExtensionAliases(EntityMeta md) {
        for (EntityMeta ext : metaManager.getExtensionBindings(md.getEntityName())) {
            extensionAlias(ext);
        }
    }

    /** 扩展列中不作为输出字段的「主实体管辖」字段：与主实体（或其他扩展）重名的字段（审计列等默认字段普遍重名，
     *  输出会造成 map 键覆盖主表值）、关联列（共享主键模式下即 id）与扩展自身主键 */
    private boolean isMainGovernedField(EntityMeta md, EntityMeta extMeta, FieldMeta fm) {
        if (md.getFieldMeta(fm.getFieldName()) != null) {
            return true;
        }
        if (extMeta.getExtensionJoinColumn() != null
                && fm.getColumnName().equalsIgnoreCase(extMeta.getExtensionJoinColumn())) {
            return true;
        }
        return extMeta.getId() != null && fm.getFieldName().equals(extMeta.getId().getFieldName());
    }

    /** 追加全部扩展输出列，每列后置逗号（与主字段循环体同构，尾逗号由调用方统一删除） */
    private void appendExtensionColumns(StringBuilder sb, EntityMeta md, List<EntityMeta> extensions) {
        for (EntityMeta ext : extensions) {
            String alias = extensionAlias(ext);
            for (FieldMeta fm : ext.getFieldMetas()) {
                if (isMainGovernedField(md, ext, fm)) {
                    continue;
                }
                sb.append(alias);
                sb.append(".");
                this.tryAppendKeywords(sb, fm.getColumnName());
                if (!fm.isEquals()) {
                    sb.append(" ");
                    appendQuotedIdentifier(sb, md, fm.getFieldName());
                }
                sb.append(",");
            }
        }
    }

    /** 裸 * 的展开形态：主表全列 + 全部扩展输出列 */
    private void appendExtensionExpandedStar(StringBuilder sb, EntityMeta md, List<EntityMeta> extensions) {
        sb.append(md.getTableAlias() != null ? md.getTableAlias() : md.getTableName());
        sb.append(".*");
        sb.append(",");
        appendExtensionColumns(sb, md, extensions);
        sb.deleteCharAt(sb.length() - 1);
    }

    /** fields 是否恰为主实体的全字段缺省集（dao/fluent 链路默认传法），是则扩展列自动并入 */
    private boolean isFullDefaultFields(EntityMeta md, String[] fields) {
        if (fields == null) {
            return false;
        }
        String[] all = md.getFieldNames();
        if (fields.length != all.length) {
            return false;
        }
        for (String field : fields) {
            if (md.getFieldMeta(field) == null) {
                return false;
            }
        }
        return true;
    }

    private void buildForeignJoins(StringBuilder sb, EntityMeta md, QueryCommand command) {
        if (command.getForeignFields() == null) {
            return;
        }
        // 按外键源字段去重：同一外键被多个 ref 引用只产生一个 JOIN；
        // 不同外键即使指向同一张目标表也各自产生独立的 JOIN 与别名。
        LinkedHashMap<String, TableForeign> joinMap = new LinkedHashMap<>();
        for (String fieldName : command.getForeignFields()) {
            String mainField = fieldName;
            int idx = fieldName.indexOf("->");
            if (idx >= 0) {
                mainField = fieldName.substring(0, idx).trim();
            }
            TableForeign tf = findForeignByMainField(md, mainField);
            if (tf != null && tf.getEnableStatus() == 1) {
                String joinKey = tf.getMainTableCol();
                if (!joinMap.containsKey(joinKey)) {
                    joinMap.put(joinKey, tf);
                }
            }
        }
        for (Map.Entry<String, TableForeign> entry : joinMap.entrySet()) {
            TableForeign tf = entry.getValue();
            EntityMeta foreignEm = metaManager.getByEntityName(tf.getForeignTable());
            String foreignAlias = buildTableAlias(foreignAliasKey(tf));
            sb.append(" left join ");
            sb.append(foreignEm.getTableName());
            sb.append(" ");
            sb.append(foreignAlias);
            sb.append(" on ");
            sb.append(md.getTableAlias() != null ? md.getTableAlias() : md.getTableName());
            sb.append(".");
            tryAppendKeywords(sb, tf.getMainTableCol());
            sb.append("=");
            sb.append(foreignAlias);
            sb.append(".");
            tryAppendKeywords(sb, tf.getForeignTableCol());
        }
    }

    private void buildCustomJoins(StringBuilder sb, EntityMeta md, QueryCommand command) {
        if (command.getJoins() == null || command.getJoins().isEmpty()) {
            return;
        }
        for (QueryJoin join : command.getJoins()) {
            EntityMeta joinMeta = metaManager.getByEntityName(join.getEntityName());
            sb.append(" ");
            sb.append(join.getJoinType());
            sb.append(" ");
            sb.append(joinMeta.getTableName());
            sb.append(" ");
            sb.append(join.getAlias());
            sb.append(" on ");
            List<QueryJoinCondition> conditions = join.getConditions();
            for (int i = 0; i < conditions.size(); i++) {
                if (i > 0) {
                    sb.append(" and ");
                }
                buildJoinCondition(sb, md, joinMeta, command, join, conditions.get(i));
            }
        }
    }

    private TableForeign findForeignByMainField(EntityMeta md, String fieldName) {
        String mainCol = md.getColumnName(fieldName);
        if (md.getTableForeigns() != null) {
            for (TableForeign tf : md.getTableForeigns()) {
                if (tf.getEnableStatus() == 1 && mainCol.equalsIgnoreCase(tf.getMainTableCol())) {
                    return tf;
                }
            }
        }
        return null;
    }

    /**
     * 为外键关联生成独立的别名分配 key。
     * <p>
     * 别名按外键源字段（而非目标表名）分配，保证两个不同外键即使指向同一张目标表，
     * 也能各自获得独立的 JOIN 别名（如 t1、t2），避免 SELECT 列引用到错误的 JOIN。
     *
     * @param tf 外键元数据
     * @return 用于 buildTableAlias 的唯一 key
     */
    private String foreignAliasKey(TableForeign tf) {
        return "fk::" + tf.getMainTableCol();
    }

    private FieldMeta chooseDisplayField(EntityMeta foreignEm) {
        if (foreignEm == null) {
            return null;
        }
        FieldMeta name = foreignEm.containsField("name") ? foreignEm.getFieldMeta("name") : null;
        if (name != null) return name;
        FieldMeta title = foreignEm.containsField("title") ? foreignEm.getFieldMeta("title") : null;
        if (title != null) return title;
        return foreignEm.getId();
    }

    private String decorateOriginalWhere(EntityMeta md, String originalWhere) {
        String res = originalWhere;
        String alias = md.getTableAlias();
        if (alias == null) {
            return res;
        }
        for (FieldMeta fm : md.getFieldMetas()) {
            String col = fm.getColumnMeta().getName();
            String pattern = "(?<!\\.)\\b" + Pattern.quote(col) + "\\b";
            res = res.replaceAll(pattern, alias + "." + col);
        }
        return res;
    }

    private String buildFromSql(EntityMeta md, QueryCommand command) {
        if (md.getTableMeta() == null) {
            return md.getTableName();
        }
        if (ColumnEncryptedEnum.EntityType.View != md.getEntityType()) {
            return md.getTableName();
        }
        String viewSql = resolveViewSql(md);
        if (StringUtils.hasText(viewSql)) {
            // 模板渲染仅对 virtual 生效；custom 原样内联，#..# 字面不静默消除
            return "(" + (isVirtualView(md) ? renderViewConstruct(viewSql, command.getViewTemplateParams()) : viewSql) + ")";
        }
        return md.getTableName();
    }

    private String resolveFromAlias(EntityMeta md, String preferredAlias) {
        if (preferredAlias != null) {
            return preferredAlias;
        }
        return isViewDerivedTable(md) ? "vt" : null;
    }

    private String resolveMainAlias(EntityMeta md, QueryCommand command) {
        if (StringUtils.hasText(command.getTableAlias())) {
            return command.getTableAlias();
        }
        if ((command.getForeignFields() != null && command.getForeignFields().length > 0)
                || (command.getJoins() != null && !command.getJoins().isEmpty())
                || !metaManager.getExtensionBindings(md.getEntityName()).isEmpty()) {
            return buildTableAlias(md.getTableName());
        }
        return null;
    }

    private boolean isViewDerivedTable(EntityMeta md) {
        if (md == null || ColumnEncryptedEnum.EntityType.View != md.getEntityType()) {
            return false;
        }
        return StringUtils.hasText(resolveViewSql(md));
    }

    private ViewMeta resolveViewMeta(EntityMeta md) {
        if (md == null) {
            return null;
        }
        return md.getViewMeta(md.getTableName());
    }

    // FROM 分派：default/materialized 按物理视图名直查（default 需库中已创建，DDL 经 /api/meta/ddl/views 批量执行；materialized 由引擎保证对象存在）；custom 原样内联 viewConstruct；virtual 渲染 @pf 模板参数后内联
    private String resolveViewSql(EntityMeta md) {
        if (md == null) {
            return null;
        }
        ViewMeta viewMeta = resolveViewMeta(md);
        if (viewMeta == null || isDefaultView(viewMeta) || isMaterializedView(viewMeta)) {
            return null;
        }
        // custom/virtual 以 viewConstruct 内联；空构造属元数据缺陷，硬失败
        if (!StringUtils.hasText(viewMeta.getViewConstruct())) {
            throw new IllegalArgumentException(String.format("视图[%s]类型[%s]的 viewConstruct 为空，无法构造查询", md.getEntityName(), viewMeta.getViewType()));
        }
        return viewMeta.getViewConstruct();
    }

    private boolean isDefaultView(ViewMeta viewMeta) {
        return viewMeta != null && ViewTypeEnum.DEFAULT.getCode().equalsIgnoreCase(viewMeta.getViewType());
    }

    private boolean isVirtualView(EntityMeta md) {
        ViewMeta viewMeta = resolveViewMeta(md);
        return viewMeta != null && ViewTypeEnum.VIRTUAL.getCode().equalsIgnoreCase(viewMeta.getViewType());
    }

    private boolean isMaterializedView(ViewMeta viewMeta) {
        return viewMeta != null && ViewTypeEnum.MATERIALIZED.getCode().equalsIgnoreCase(viewMeta.getViewType());
    }

    private void buildJoinCondition(StringBuilder sb, EntityMeta mainMeta, EntityMeta joinMeta, QueryCommand command, QueryJoin join, QueryJoinCondition condition) {
        if (StringUtils.hasText(condition.getRawExpression())) {
            sb.append(condition.getRawExpression());
            return;
        }
        appendQualifiedReference(sb, mainMeta, joinMeta, command, join, condition.getLeftField());
        sb.append(StringUtils.hasText(condition.getOperator()) ? condition.getOperator() : "=");
        appendQualifiedReference(sb, mainMeta, joinMeta, command, join, condition.getRightField());
    }

    private void appendQualifiedReference(StringBuilder sb, EntityMeta mainMeta, EntityMeta joinMeta, QueryCommand command, QueryJoin join, String reference) {
        if (!StringUtils.hasText(reference)) {
            return;
        }
        if (reference.contains(".")) {
            String[] parts = reference.split("\\.", 2);
            String alias = parts[0];
            String field = parts[1];
            if (alias.equals(command.getTableAlias()) || alias.equals(mainMeta.getTableAlias())) {
                appendQualifiedColumn(sb, alias, resolveColumn(mainMeta, field));
                return;
            }
            if (alias.equals(join.getAlias())) {
                appendQualifiedColumn(sb, alias, resolveColumn(joinMeta, field));
                return;
            }
            appendQualifiedColumn(sb, alias, field);
            return;
        }
        if (mainMeta.containsField(reference)) {
            appendQualifiedColumn(sb, mainMeta.getTableAlias() != null ? mainMeta.getTableAlias() : mainMeta.getTableName(), resolveColumn(mainMeta, reference));
            return;
        }
        appendQualifiedColumn(sb, join.getAlias(), resolveColumn(joinMeta, reference));
    }

    private void appendQualifiedColumn(StringBuilder sb, String alias, String column) {
        sb.append(alias);
        sb.append(".");
        tryAppendKeywords(sb, column);
    }

    private String resolveColumn(EntityMeta entityMeta, String fieldOrColumn) {
        if (entityMeta.containsField(fieldOrColumn)) {
            return entityMeta.getFieldMeta(fieldOrColumn).getColumnName();
        }
        try {
            FieldMeta fieldMeta = entityMeta.getFieldMetaByColumn(fieldOrColumn);
            if (fieldMeta != null) {
                return fieldMeta.getColumnName();
            }
        } catch (Exception ignored) {
        }
        return fieldOrColumn;
    }

}
