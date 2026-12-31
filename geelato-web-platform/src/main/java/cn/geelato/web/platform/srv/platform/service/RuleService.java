package cn.geelato.web.platform.srv.platform.service;

import cn.geelato.core.Fn;
import cn.geelato.core.GlobalContext;
import cn.geelato.core.SessionCtx;
import cn.geelato.core.mql.MetaQLManager;
import cn.geelato.core.mql.command.DeleteCommand;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.mql.execute.BoundPageSql;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.EntityMeta;
import cn.geelato.core.meta.model.field.FieldMeta;
import cn.geelato.core.meta.model.field.FunctionFieldValue;
import cn.geelato.core.orm.Dao;
import cn.geelato.core.orm.TransactionHelper;
import cn.geelato.core.orm.event.OrmOperationScope;
import cn.geelato.core.sql.SqlManager;
import cn.geelato.web.platform.utils.CacheUtil;
import cn.geelato.web.platform.cache.MetaCacheProvider;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.collections.map.HashedMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionStatus;

import java.util.*;

/**
 * @author geelato
 */
@Component
@Slf4j
public class RuleService {


    @Autowired
    @Qualifier("dynamicDao")
    public Dao dao;
    private final MetaQLManager gqlManager = MetaQLManager.singleInstance();
    private final SqlManager sqlManager = SqlManager.singleInstance();
    private final MetaManager metaManager = MetaManager.singleInstance();
    private final static String VARS_PARENT = "$parent";
    private final static String VARS_CTX = "$ctx";
    private final static String VARS_FN = "$fn";
    private final MetaCacheProvider<Object> metaCache = new MetaCacheProvider<>();


    public Map<String, Object> queryForMap(String gql) throws DataAccessException {
        QueryCommand command = gqlManager.generateQuerySql(gql);
        try (var scope = OrmOperationScope.open("query", command)) {
            return scope.success(queryForMap(command, scope));
        }
    }

    private Map<String, Object> queryForMap(QueryCommand command, OrmOperationScope scope) {
        cn.geelato.core.mql.MqlQueryProcessor.getInstance().processQueryCommandFunctions(command);
        BoundSql boundSql = sqlManager.generateQuerySql(command);
        if (!cacheEnabledFor(command)) {
            return observeQuery(scope, command, boundSql, dao.queryForMap(boundSql), false, null);
        }
        String key = buildCacheKey(command, "map");
        if (metaCache.exists(key)) {
            Object cached = metaCache.getCache(key);
            if (cached instanceof Map) {
                return observeQuery(scope, command, boundSql, (Map<String, Object>) cached, true, null);
            }
        }
        Map<String, Object> result = dao.queryForMap(boundSql);
        metaCache.putCache(key, result);
        return observeQuery(scope, command, boundSql, result, false, null);
    }

    public <T> T queryForObject(String gql, Class<T> requiredType) throws DataAccessException {
        QueryCommand command = gqlManager.generateQuerySql(gql);
        try (var scope = OrmOperationScope.open("query", command)) {
            return scope.success(queryForObject(command, requiredType, scope));
        }
    }

    private <T> T queryForObject(QueryCommand command, Class<T> requiredType, OrmOperationScope scope) {
        cn.geelato.core.mql.MqlQueryProcessor.getInstance().processQueryCommandFunctions(command);
        BoundSql boundSql = sqlManager.generateQuerySql(command);
        if (!cacheEnabledFor(command)) {
            return observeQuery(scope, command, boundSql, dao.queryForObject(boundSql, requiredType), false, null);
        }
        String key = buildCacheKey(command, "obj:" + requiredType.getSimpleName());
        if (metaCache.exists(key)) {
            Object cached = metaCache.getCache(key);
            try{
                return observeQuery(scope, command, boundSql, (T) cached, true, null);
            }catch (ClassCastException e){
                // fall through to query
            }
        }
        T result = dao.queryForObject(boundSql, requiredType);
        if (requiredType == String.class || Number.class.isAssignableFrom(requiredType) || requiredType == Boolean.class) {
            metaCache.putCache(key, result);
        }
        return observeQuery(scope, command, boundSql, result, false, null);
    }


    public Map<String, Object> queryForMapList(String gql, boolean withMeta) {
        return queryForMapList(gql, withMeta, Collections.emptyMap());
    }

    public Map<String, Object> queryForMapList(String gql, boolean withMeta, Map<String, Map<String, Object>> queryParamsByEntity) {
        cn.geelato.core.mql.MqlQueryProcessor.ProcessedQuery processed =
                cn.geelato.core.mql.MqlQueryProcessor.getInstance().process(gql, queryParamsByEntity);
        try (var scope = OrmOperationScope.open("query", processed.getCommand())) {
            return scope.success(queryForMapList(processed, withMeta, scope));
        }
    }

    private Map<String, Object> queryForMapList(cn.geelato.core.mql.MqlQueryProcessor.ProcessedQuery processed,
                                               boolean withMeta, OrmOperationScope scope) {
        QueryCommand command = processed.getCommand();
        BoundPageSql boundPageSql = processed.getBoundPageSql();
        Object meta = withMeta ? metaManager.getByEntityName(command.getEntityName()).getSimpleFieldMetas(command.getFields()) : null;
        boolean materialized = metaManager.isMaterializedEntity(command.getEntityName());
        if (!cacheEnabledFor(command)) {
            List<Map<String, Object>> list = dao.queryForMapList(boundPageSql);
            Long total = resolvePageTotal(command, boundPageSql, list);
            list = mergeSummaryRows(command, boundPageSql, list);
            observeQuery(scope, command, boundPageSql.getBoundSql(), list, false, total);
            return createPageResult(list, command.getPageNum(), command.getPageSize(), total, meta, false, materialized);
        }
        String kList = buildCacheKey(command, "list");
        String kTotal = buildCacheKey(command, "total");
        if (metaCache.exists(kList) && metaCache.exists(kTotal)) {
            List<Map<String, Object>> cachedList = (List<Map<String, Object>>) metaCache.getCache(kList);
            Long cachedTotal = (Long) metaCache.getCache(kTotal);
            observeQuery(scope, command, boundPageSql.getBoundSql(), cachedList, true, cachedTotal);
            return createPageResult(cachedList, command.getPageNum(), command.getPageSize(), cachedTotal, meta, true, materialized);
        }
        List<Map<String, Object>> list = dao.queryForMapList(boundPageSql);
        Long total = resolvePageTotal(command, boundPageSql, list);
        list = mergeSummaryRows(command, boundPageSql, list);
        if (isCacheableResult(command, list)) {
            metaCache.putCache(kList, list);
            metaCache.putCache(kTotal, total);
        }
        observeQuery(scope, command, boundPageSql.getBoundSql(), list, false, total);
        return createPageResult(list, command.getPageNum(), command.getPageSize(), total, meta, false, materialized);
    }

    /**
     * @summary 存在时执行小计/合计 SQL 并按组序归并进明细（total 保持明细总数，dataSize 为混排后行数）。
     * summary SQL 与主查询共用 FROM/WHERE 与动态数据源，物化视图路由天然生效。
     */
    private List<Map<String, Object>> mergeSummaryRows(QueryCommand command, BoundPageSql boundPageSql, List<Map<String, Object>> details) {
        if (command.getSummarySpec() == null) {
            return details;
        }
        List<Map<String, Object>> subtotals = dao.queryForMapListBySql(boundPageSql.getSummarySql());
        Map<String, Object> totalRow = null;
        if (boundPageSql.getSummaryTotalSql() != null) {
            List<Map<String, Object>> totalRows = dao.queryForMapListBySql(boundPageSql.getSummaryTotalSql());
            totalRow = totalRows != null && !totalRows.isEmpty() ? totalRows.get(0) : null;
        }
        return cn.geelato.core.mql.summary.MqlSummaryMerger.merge(command, details, subtotals, totalRow);
    }

    /**
     * @param entity 与platform_tree_node 关联的业务实体带有tree_node_id字段
     */
    public List<Map> queryForTreeNodeList(String entity, Long treeId) {
        if (!metaManager.containsEntity(entity)) {
            throw new IllegalArgumentException("不存在该实体");
        }
        Map params = new HashedMap();
        EntityMeta entityMeta = metaManager.getByEntityName(entity);
        params.put("tableName", entityMeta.getTableName());
        params.put("treeId", treeId);
        return dao.queryForMapList("select_tree_node_left_join", params);
    }

    /**
     * @param entity 与platform_tree_node 关联的业务实体带有tree_node_id字段
     */
    public List<Map> queryForTree(String entity, long treeId, String childrenKey) {
        return toTree(queryForTreeNodeList(entity, treeId), treeId, childrenKey);
    }

    /**
     * 将列表数据转换为树形结构
     *
     * @param itemList    数据列表，包含每个元素的基本信息
     * @param parentId    父级ID，用于确定树形结构的根节点
     * @param childrenKey 子节点键名，例如 "items"、"children"，用于在树形结构中存储子节点
     * @return 转换后的树形结构列表
     */
    private List<Map> toTree(List<Map> itemList, long parentId, String childrenKey) {
        List<Map> resultList = new ArrayList<>();
        List<Map> toParseList = new ArrayList<>();
        for (Map item : itemList) {
            long parent = Long.parseLong(item.get("tn_parent").toString());
            if (parentId == parent) {
                resultList.add(item);
            } else {
                toParseList.add(item);
            }
        }

        if (!resultList.isEmpty()) {
            for (Map item : resultList) {
                List<Map> items = toTree(toParseList, Long.parseLong(item.get("tn_id").toString()), childrenKey);
                if (!items.isEmpty()) {
                    item.put(childrenKey, items);
                }
            }
        }

        return resultList;
    }

    public Map<String, Object> queryForMultiMapList(String gql, boolean withMeta) {
        return queryForMultiMapList(gql, withMeta, Collections.emptyMap());
    }

    public Map<String, Object> queryForMultiMapList(String gql, boolean withMeta, Map<String, Map<String, Object>> queryParamsByEntity) {
        List<QueryCommand> commandList = gqlManager.generateMultiQuerySql(gql);
        try (var scope = OrmOperationScope.open("multiQuery", commandList, false)) {
            return scope.success(queryForMultiMapList(commandList, withMeta, queryParamsByEntity, scope));
        }
    }

    private Map<String, Object> queryForMultiMapList(List<QueryCommand> commandList, boolean withMeta,
            Map<String, Map<String, Object>> queryParamsByEntity, OrmOperationScope scope) {
        Map<String, Map<String, Object>> dataMap = new HashMap<>();
        // cache=true 要求全部实体启用缓存且全部命中
        boolean allCached = true;
        for (QueryCommand command : commandList) {
            cn.geelato.core.mql.MqlQueryProcessor.getInstance().applyViewTemplateParams(command, queryParamsByEntity);
            cn.geelato.core.mql.MqlQueryProcessor.getInstance().processQueryCommandFunctions(command);
            BoundPageSql boundPageSql = sqlManager.generatePageQuerySql(command);
            boolean entityCacheEnabled = cacheEnabledFor(command);
            String kList = buildCacheKey(command, "list");
            String kTotal = buildCacheKey(command, "total");
            List<Map<String, Object>> list;
            Long total;
            boolean cacheHit = entityCacheEnabled && metaCache.exists(kList) && metaCache.exists(kTotal);
            if (cacheHit) {
                list = (List<Map<String, Object>>) metaCache.getCache(kList);
                total = (Long) metaCache.getCache(kTotal);
            } else {
                allCached = false;
                list = dao.queryForMapList(boundPageSql);
                total = resolvePageTotal(command, boundPageSql, list);
                if (entityCacheEnabled && isCacheableResult(command, list)) {
                    metaCache.putCache(kList, list);
                    metaCache.putCache(kTotal, total);
                }
            }
            Object meta = withMeta ? metaManager.getByEntityName(command.getEntityName()).getSimpleFieldMetas(command.getFields()) : null;
            observeQuery(scope, command, boundPageSql.getBoundSql(), list, cacheHit, total);
            dataMap.put(command.getEntityName(), createPageResult(list, command.getPageNum(), command.getPageSize(), total, meta, false,
                    metaManager.isMaterializedEntity(command.getEntityName())));
        }
        Map<String, Object> result = new HashMap<>();
        result.put("data", dataMap);
        if (allCached) {
            result.put("cache", true);
        }
        return result;
    }

    /**
     * 构建 MQL 查询缓存 Key（platform 层）。
     * <p>
     * 格式：mql:{tenantCode}:{entityName}:{md5(tenant|entity|signature)}:{suffix}
     * <p>
     * 设计：
     * <ul>
     *   <li>core 层的 {@link QueryCommand#signatureString()} 提供查询规范化签名（不含缓存概念），
     *       其中 where 覆盖租户过滤、owhere 覆盖数据权限规则——数据权限不同的用户天然不同 key</li>
     *   <li>platform 层在此叠加 tenant 维度并做 md5 压缩，所有缓存语义集中在本方法</li>
     *   <li>tenantCode 既作前缀又纳入 md5 输入，多租户双重隔离</li>
     * </ul>
     *
     * @param command 查询命令（parse + SPI 注入 + @pf 填充应已完成）
     * @param suffix  返回形态后缀，如 "list" / "total" / "map" / "obj:String" / "col:String"
     */
    String buildCacheKey(QueryCommand command, String suffix) {
        String tenant = SessionCtx.getCurrentTenantCode();
        String tenantSeg = (tenant == null || tenant.isEmpty()) ? "_" : tenant;
        String sig = tenantSeg + "|" + command.getEntityName() + "|" + command.signatureString();
        String hash = DigestUtils.md5Hex(sig).toUpperCase();
        return "mql:" + tenantSeg + ":" + command.getEntityName() + ":" + hash + ":" + suffix;
    }

    /** 无分页全量查询防灌爆:仅分页查询或结果行数受限时才回填缓存 */
    private static final int MAX_CACHEABLE_ROWS = 500;

    /** 两级门控:全局开关开启且实体 cache_type 为 BackEnd/BackEndAndFrontEnd */
    static boolean cacheEnabledFor(QueryCommand command) {
        return GlobalContext.getMetaQueryCacheOption()
                && backEndCacheEnabled(command == null ? null : command.getEntityName());
    }

    /** 实体未注册或 cacheType 为 null/None/FrontEnd 时不缓存 */
    static boolean backEndCacheEnabled(String entityName) {
        if (entityName == null || entityName.isEmpty()) {
            return false;
        }
        EntityMeta entityMeta = MetaManager.singleInstance().getByEntityName(entityName);
        return entityMeta != null && entityMeta.isBackEndCacheEnabled();
    }

    /** 分页查询恒可入;非分页仅限小结果集 */
    static boolean isCacheableResult(QueryCommand command, List<?> result) {
        if (command.isPagingQuery()) {
            return true;
        }
        return result == null || result.size() <= MAX_CACHEABLE_ROWS;
    }

    /**
     * total 可从数据行精确推导时直接派生（全量查询 / 主键等值检索 / 首页未满，见
     * {@link cn.geelato.core.orm.PageTotalStrategy}），跳过 count SQL；推导不出（非首页、
     * 首页恰好取满且无主键条件等）仍执行 count，保证 total 恒等于真实总数。
     */
    private Long resolvePageTotal(QueryCommand command, BoundPageSql boundPageSql, List<Map<String, Object>> list) {
        int rowNum = list != null ? list.size() : 0;
        boolean uniqueKeyBounded = cn.geelato.core.orm.PageTotalStrategy.uniqueKeyBounded(command, metaManager);
        if (cn.geelato.core.orm.PageTotalStrategy.totalDerivable(uniqueKeyBounded, command, rowNum)) {
            log.debug("meta list count skipped: entity={}, pageNum={}, pageSize={}, rows={}",
                    command.getEntityName(), command.getPageNum(), command.getPageSize(), rowNum);
            return (long) rowNum;
        }
        return dao.queryTotal(boundPageSql);
    }

    private Map<String, Object> createPageResult(List<Map<String, Object>> list, long page, int size, Long total, Object meta, boolean cache, boolean materialized) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("data", list);
        result.put("page", page);
        result.put("size", size);
        result.put("dataSize", list != null ? list.size() : 0);
        result.put("total", total != null ? total : 0L);
        if (meta != null) {
            result.put("meta", meta);
        }
        if (cache) {
            result.put("cache", true);
        }
        if (materialized) {
            result.put("materialized", true);
        }
        return result;
    }


    public <T> List<T> queryForOneColumnList(String gql, Class<T> elementType) throws DataAccessException {
        QueryCommand command = gqlManager.generateQuerySql(gql);
        try (var scope = OrmOperationScope.open("query", command)) {
            return scope.success(queryForOneColumnList(command, elementType, scope));
        }
    }

    private <T> List<T> queryForOneColumnList(QueryCommand command, Class<T> elementType, OrmOperationScope scope) {
        cn.geelato.core.mql.MqlQueryProcessor processor = cn.geelato.core.mql.MqlQueryProcessor.getInstance();
        processor.processQueryCommandFunctions(command);
        BoundSql boundSql = sqlManager.generateQuerySql(command);
        if (!cacheEnabledFor(command)) {
            return observeQuery(scope, command, boundSql, dao.queryForOneColumnList(boundSql, elementType), false, null);
        }
        String key = buildCacheKey(command, "col:" + elementType.getSimpleName());
        if (metaCache.exists(key)) {
            Object cached = metaCache.getCache(key);
            try{
                return observeQuery(scope, command, boundSql, (List<T>) cached, true, null);
            }catch (ClassCastException e){
                // fall through to query
            }
        }
        List<T> result = dao.queryForOneColumnList(boundSql, elementType);
        if (isCacheableResult(command, result)) {
            metaCache.putCache(key, result);
        }
        return observeQuery(scope, command, boundSql, result, false, null);
    }

    private <T> T observeQuery(OrmOperationScope scope, QueryCommand command, BoundSql sql,
                               T result, boolean cacheHit, Long total) {
        int rows = result == null ? 0 : result instanceof Collection<?> items ? items.size() : 1;
        return scope.queryResult(dao, command, sql, result, cacheHit, total, rows);
    }

    //    @Transactional(
//            transactionManager = "dynamicDataSourceTransactionManager",
//            propagation = Propagation.REQUIRED,
//            isolation = Isolation.READ_COMMITTED,
//            rollbackFor = Exception.class
//    )
    public String save(String biz, String gql) {
        SaveCommand command = gqlManager.generateSaveSql(gql, getSessionCtx());
        try (var scope = OrmOperationScope.open("save", command)) {
            String result;
            if (command.isHasExtensionCommands()) {
                // 扩展模型（@ExtensionOf）联动：命令树含扩展子命令时走事务版，主表与扩展表同事务原子提交；
                // #子实体 等原有子命令不置该标志，保持原无事务路径，行为不变
                DataSourceTransactionManager tm = new DataSourceTransactionManager(dao.getJdbcTemplate().getDataSource());
                TransactionStatus status = TransactionHelper.beginTransaction(tm);
                result = recursiveSave(command, tm, status);
            } else {
                result = recursiveSave(command);
            }
            return "saveFail".equals(result) ? result : scope.success(result);
        }
    }

    public Object batchSave(String gql, Boolean transaction) {
        List<String> returnPks = new ArrayList<>();
        List<SaveCommand> commandList = gqlManager.generateBatchSaveSql(gql, getSessionCtx());
        try (var scope = OrmOperationScope.open("batchSave", commandList, false)) {
            if (transaction) {
                DataSourceTransactionManager tm = new DataSourceTransactionManager(dao.getJdbcTemplate().getDataSource());
                TransactionStatus status = TransactionHelper.beginTransaction(tm);
                try {
                    for (SaveCommand saveCommand : commandList) {
                        String pkValue = recursiveBatchSave(saveCommand);
                        if ("saveFail".equals(pkValue)) {
                            TransactionHelper.rollbackTransaction(tm, status);
                            returnPks.clear();
                            return returnPks;
                        }
                        returnPks.add(pkValue);
                    }
                    TransactionHelper.commitTransaction(tm, status);
                } catch (RuntimeException | Error ex) {
                    if (!status.isCompleted()) {
                        try {
                            TransactionHelper.rollbackTransaction(tm, status);
                        } catch (RuntimeException rollbackError) {
                            ex.addSuppressed(rollbackError);
                        }
                    }
                    throw ex;
                }
            } else {
                for (SaveCommand saveCommand : commandList) {
                    BoundSql boundSql = sqlManager.generateSaveSql(saveCommand);
                    String pkValue = dao.save(boundSql);
                    saveCommand.setExecution(!"saveFail".equals(pkValue));
                    if (!"saveFail".equals(pkValue)) {
                        returnPks.add(pkValue);
                    }
                }
            }
            return scope.success(returnPks);
        }
    }


    public Object multiSave(String gql) {
        List<SaveCommand> commandList = gqlManager.generateMultiSaveSql(gql, getSessionCtx());
        try (var scope = OrmOperationScope.open("multiSave", commandList, false)) {
            List<BoundSql> boundSqlList = sqlManager.generateBatchSaveSql(commandList);
            return scope.success(dao.multiSave(boundSqlList));
        }
    }

    /**
     * 递归执行，存在需解析依赖变更的情况
     * 不执行业务规则检查
     */
    public String recursiveSave(SaveCommand command, DataSourceTransactionManager dataSourceTransactionManager, TransactionStatus transactionStatus) {
        command.getValueMap().forEach((key, value) -> {
            if (value != null && !(value instanceof FunctionFieldValue)) {
                command.getValueMap().put(key, parseValueExp(command, value, 0));
            }
        });
        BoundSql boundSql = sqlManager.generateSaveSql(command);
        String rtnValue;
        try {
            // 实体归属切库由 DataSourceInterceptor 切面按 BoundSql 实体名完成，此处不再手写
            rtnValue = dao.save(boundSql);
            String cacheKey = command.getEntityName() + "_" + rtnValue;
            if (CacheUtil.exists(cacheKey)) {
                CacheUtil.remove(cacheKey);
            }
        } catch (Exception e) {
            TransactionHelper.rollbackTransaction(dataSourceTransactionManager, transactionStatus);
            throw e;
        }
        command.setExecution(!"saveFail".equals(rtnValue));
        if (command.hasCommands()) {
            command.getCommands().forEach(subCommand -> {
                try {
                    recursiveSave(subCommand, dataSourceTransactionManager, transactionStatus);
                } catch (Exception e) {
                    if (!transactionStatus.isCompleted()) {
                        TransactionHelper.rollbackTransaction(dataSourceTransactionManager, transactionStatus);
                    }
                    throw e;
                }
            });
        }

        if (command.getParentCommand() == null && command.getExecution()) {
            TransactionHelper.commitTransaction(dataSourceTransactionManager, transactionStatus);
            log.info("transactionCommit");
        } else if (!command.getExecution() && !"transactionRollback".equals(rtnValue)) {
            TransactionHelper.rollbackTransaction(dataSourceTransactionManager, transactionStatus);
            rtnValue = "transactionRollback";
            log.info("transactionRollback");
        }

        return rtnValue;
    }

    private String recursiveBatchSave(SaveCommand command) {
        BoundSql boundSql = sqlManager.generateSaveSql(command);
        // 实体归属切库由 DataSourceInterceptor 切面按 BoundSql 实体名完成，此处不再手写
        String rtnValue = dao.save(boundSql);
        command.setExecution(!"saveFail".equals(rtnValue));
        if (!command.getExecution()) {
            return rtnValue;
        }
        if (command.hasCommands()) {
            for (SaveCommand subCommand : command.getCommands()) {
                subCommand.getValueMap().forEach((key, value) -> {
                    if (value != null && !(value instanceof FunctionFieldValue)) {
                        subCommand.getValueMap().put(key, parseValueExp(subCommand, value, 0));
                    }
                });
                if ("saveFail".equals(recursiveBatchSave(subCommand))) {
                    command.setExecution(false);
                    return "saveFail";
                }
            }
        }
        return rtnValue;
    }

    public String recursiveSave(SaveCommand command) {
        BoundSql boundSql = sqlManager.generateSaveSql(command);
        String rtnValue = dao.save(boundSql);
        //todo 缓存清除
        String cacheKey = command.getEntityName() + "_" + rtnValue;
        if (CacheUtil.exists(cacheKey)) {
            CacheUtil.remove(cacheKey);
        }
        command.setExecution(!"saveFail".equals(rtnValue));
        if (!command.getExecution()) {
            return rtnValue;
        }
        if (command.hasCommands()) {
            for (SaveCommand subCommand : command.getCommands()) {
                subCommand.getValueMap().forEach((key, value) -> {
                    if (value != null && !(value instanceof FunctionFieldValue) ) {
                        subCommand.getValueMap().put(key, parseValueExp(subCommand, value, 0));
                    }
                });
                if ("saveFail".equals(recursiveSave(subCommand))) {
                    command.setExecution(false);
                    return "saveFail";
                }
            }
        }
        return rtnValue;
    }

    /**
     * 解析值表达式
     * <p>
     * 解析给定的值表达式，并根据表达式的类型返回相应的值。
     *
     * @param currentCommand 当前保存命令对象，用于获取父命令和值映射
     * @param valueExp       要解析的值表达式，例如：$parent.name
     * @param times          递归调用的次数，初次调用时传入0，之后每次递归调用时自增
     * @return 根据表达式类型返回相应的值，如果无法解析则返回null
     */
    private Object parseValueExp(SaveCommand currentCommand, Object valueExp, int times) {
        String valueExpTrim = valueExp.toString().trim();
        if (valueExpTrim.startsWith(VARS_CTX)) {
            // 检查是否存在变更$ctx.userId等
            return getSessionCtx().get(valueExpTrim.substring(VARS_CTX.length() + 1));
        } else if (valueExpTrim.startsWith(VARS_FN)) {
            String fnName = valueExpTrim.substring(VARS_FN.length() + 1);
            // 检查是否存在变更$fn.now等
            return switch (fnName) {
                case "now", "nowDateTime" -> Fn.nowDateTime();
                case "nowDate" -> Fn.nowDate();
                default -> null;
            };
        } else if (valueExpTrim.startsWith(VARS_PARENT)) {
            // 检查是否存在变量$parent
            return parseValueExp((SaveCommand) currentCommand.getParentCommand(), valueExpTrim.substring(VARS_PARENT.length() + 1), times + 1);
        } else {
            if (times == 0) {
                // 如果是第一次且无VARS_PARENT关键字，则直接返回值
                return valueExp;
            } else {
                // 如果是updateCommand，id值不在valueMap中，可从PK值中获取
                // 如果是insertCommand，由于在执行子command时，父command已执行，此时已创建了新的id，存在valueMap中
                if (currentCommand.getValueMap().containsKey(valueExpTrim)) {
                    return currentCommand.getValueMap().get(valueExpTrim);
                } else if ("id".equals(valueExpTrim)) {
                    return currentCommand.getPK();
                }
                log.error("parseValueExp:通过表达式变量：{}获取不到值。", valueExp);
                // throw new DaoException("dao exception:通过表达式变量：" + valueExp + "获取不到值。");
                return null;
            }
        }
    }

    /**
     * 删除操作
     * <p>在删除之前，依据业务代码，从配置的业务规则库中读取规则，对command中的数据进行预处理，如更改相应的参数数据。</p>
     *
     * @param biz 业务代码
     * @return 主健值
     */
    public int delete(String biz, String id) {
        FilterGroup filterGroup;

        if (id.contains(",")) {
            filterGroup = new FilterGroup().addFilter("id", FilterGroup.Operator.in, id);
        } else {
            filterGroup = new FilterGroup().addFilter("id", id);
        }

        BoundSql boundSql = sqlManager.generateDeleteSql(biz, filterGroup);
        // 扩展模型（@ExtensionOf）联动删除：主实体有绑定时，主表与扩展表同事务删除（multiDelete 模板，事件链完整）
        List<EntityMeta> extensions = metaManager.getExtensionBindings(biz);
        if (extensions.isEmpty()) {
            return dao.delete(boundSql);
        }
        List<BoundSql> boundSqlList = new ArrayList<>();
        boundSqlList.add(boundSql);
        for (EntityMeta ext : extensions) {
            FieldMeta joinField = ext.getFieldMetaByColumn(ext.getExtensionJoinColumn());
            String joinFieldName = joinField != null ? joinField.getFieldName() : ext.getExtensionJoinColumn();
            FilterGroup extFilter = id.contains(",")
                    ? new FilterGroup().addFilter(joinFieldName, FilterGroup.Operator.in, id)
                    : new FilterGroup().addFilter(joinFieldName, id);
            // 级联删除专用入口：扩展实体不可独立删除，此处的删除随主实体联动
            boundSqlList.add(sqlManager.generateExtensionCascadeDeleteSql(ext.getEntityName(), extFilter));
        }
        return dao.multiDelete(boundSqlList);
    }

    public int deleteByGql(String biz, String gql) {
        // 一期不联动扩展删除（gql 条件删除的被删主键集未知，需先查后删，按需扩展）
        DeleteCommand command = gqlManager.generateDeleteSql(gql, getSessionCtx());
        try (var scope = OrmOperationScope.open("delete", command)) {
            BoundSql boundSql = sqlManager.generateDeleteSql(command);
            return scope.success(dao.delete(boundSql));
        }
    }

    /**
     * @return 当前会话信息
     */
    protected SessionCtx getSessionCtx() {
        return new SessionCtx();
    }


}
