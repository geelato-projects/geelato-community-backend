package cn.geelato.core.sql;

import cn.geelato.core.AbstractManager;
import cn.geelato.core.mql.command.*;
import cn.geelato.core.mql.execute.BoundPageSql;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.EntityMeta;
import cn.geelato.core.sql.provider.*;
import cn.geelato.lang.meta.DeleteMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.Assert;

import java.util.*;

/**
 * 基于元数据的sql语句管理器
 * <p>创建sql语句</p>
 *
 * @author geemeta
 */
@Slf4j
@SuppressWarnings("rawtypes")
public class SqlManager extends AbstractManager {
    private static SqlManager instance;
    private final MetaManager metaManager = MetaManager.singleInstance();
    private final MetaQuerySqlProvider metaQuerySqlProvider = new MetaQuerySqlProvider();
    private final MetaInsertSqlProvider metaInsertSqlProvider = new MetaInsertSqlProvider();
    private final MetaUpdateSqlProvider metaUpdateSqlProvider = new MetaUpdateSqlProvider();
    private final MetaDeleteSqlProvider metaDeleteSqlProvider = new MetaDeleteSqlProvider();

    public static SqlManager singleInstance() {
        lock.lock();
        if (instance == null) {
            instance = new SqlManager();
        }
        lock.unlock();
        return instance;
    }

    private SqlManager() {
        log.info("SqlManager Instancing...");
    }

    /**
     * 扩展模型（@ExtensionOf）数据通道门禁：扩展实体不可作为独立实体读写——
     * 这是与外键目标的本质区别（外键目标表是独立实体、有自己的生命周期；扩展表是主实体
     * 逻辑宽表的延伸，无独立生命周期）。独立写会产生孤儿扩展行、破坏 1:1 完整性。
     * 仅拦截数据读写入口；元数据管理端点（defined/entityNames 等）不受影响。
     */
    private void assertNotExtensionEntity(String entityName, String operation) {
        if (metaManager.isExtensionEntity(entityName)) {
            EntityMeta em = metaManager.getByEntityName(entityName);
            throw new IllegalArgumentException(String.format(
                    "实体 %s 是 %s 的扩展模型（@ExtensionOf），不支持独立%s，请通过主实体操作。",
                    entityName, em.getExtensionOfEntityName(), operation));
        }
    }

    //========================================================
    //                  基于元数据  gql                      ==
    //========================================================
    public BoundSql generateQuerySql(QueryCommand command) {
        assertNotExtensionEntity(command.getEntityName(), "查询");
        return metaQuerySqlProvider.generate(command);
    }

    public BoundPageSql generatePageQuerySql(QueryCommand command) {
        assertNotExtensionEntity(command.getEntityName(), "查询");
        BoundPageSql boundPageSql = new BoundPageSql();
        boundPageSql.setBoundSql(metaQuerySqlProvider.generate(command));
        boundPageSql.setCountSql(metaQuerySqlProvider.buildCountSql(command));
        if (command.getSummarySpec() != null) {
            boundPageSql.setSummarySql(metaQuerySqlProvider.buildSummarySql(command));
            boundPageSql.setSummaryTotalSql(metaQuerySqlProvider.buildSummaryTotalSql(command));
        }
        return boundPageSql;
    }

    public BoundSql generateSaveSql(SaveCommand command) {
        // 扩展联动子命令（upsertOnZeroUpdate 标志，联动机制内部生成）放行；用户直构/fluent 生成的命令拦截
        if (!command.isUpsertOnZeroUpdate()) {
            assertNotExtensionEntity(command.getEntityName(), "保存");
        }
        if (command.getCommandType() == CommandType.Update) {
            return metaUpdateSqlProvider.generate(command);
        } else {
            return metaInsertSqlProvider.generate(command);
        }
    }

    public List<BoundSql> generateBatchSaveSql(List<SaveCommand> commandList) {
        List<BoundSql> boundSqlList = new ArrayList<>();
        for (SaveCommand saveCommand : commandList) {
            boundSqlList.add(generateSaveSql(saveCommand));
        }
        return boundSqlList;
    }

    public BoundSql generateDeleteSql(DeleteCommand command) {
        assertNotExtensionEntity(command.getEntityName(), "删除");
        return metaDeleteSqlProvider.generate(command);
    }

    /**
     * 扩展模型级联删除专用（主实体删除时 RuleService 对扩展表生成联动删除语句）：
     * 跳过扩展实体独立读写门禁——此处正是唯一合法的扩展删除入口（随主实体联动）。
     */
    public BoundSql generateExtensionCascadeDeleteSql(String entityName, FilterGroup filterGroup) {
        DeleteCommand deleteCommand = new DeleteCommand();
        EntityMeta em = metaManager.getByEntityName(entityName);
        deleteCommand.setEntityName(em.getEntityName());
        deleteCommand.setDeleteMode(DeleteCommands.resolve(em, false));
        if (deleteCommand.getDeleteMode() == DeleteMode.LOGIC) {
            DeleteCommands.fillLogicDeleteValues(deleteCommand, em);
        }
        deleteCommand.setWhere(filterGroup);
        return metaDeleteSqlProvider.generate(deleteCommand);
    }


    //========================================================
    //                  基于元数据  model                   ==
    //========================================================
    public <T> BoundSql generateQueryForObjectOrMapSql(Class<T> clazz, FilterGroup filterGroup, String orderBy) {
        return generateQuerySql(clazz, false, filterGroup, orderBy, null);
    }

    public <T> BoundSql generateQueryForListSql(Class<T> clazz, FilterGroup filterGroup, String orderBy) {
        return generateQuerySql(clazz, true, filterGroup, orderBy, null);
    }

    /**
     * @param clazz       查询的实体
     * @param filterGroup 过滤条件
     * @param field       指定实体中的查询列，单列
     * @return 单列列表查询语句
     */
    public <T> BoundSql generateQueryForListSql(Class<T> clazz, FilterGroup filterGroup, String orderBy, String field) {
        return generateQuerySql(clazz, true, filterGroup, orderBy, new String[]{field});
    }

    /**
     * @param clazz       查询的实体
     * @param filterGroup 过滤条件
     * @param fields      指定实体中的查询列，多列
     * @return 多列列表查询语句
     */
    public <T> BoundSql generateQueryForListSql(Class<T> clazz, FilterGroup filterGroup, String orderBy, String[] fields) {
        return generateQuerySql(clazz, true, filterGroup, orderBy, fields);
    }


    /**
     * @param clazz       查询的实体
     * @param isArray     是否查询多条记录，true：是，false：否
     * @param filterGroup 过滤条件
     * @param fields      指定实体中的查询列，多列
     * @return 多列列表查询语句
     */
    private <T> BoundSql generateQuerySql(Class<T> clazz, boolean isArray, FilterGroup filterGroup, String orderBy, String[] fields) {
        QueryCommand queryCommand = new QueryCommand();
        EntityMeta em = metaManager.get(clazz);
        assertNotExtensionEntity(em.getEntityName(), "查询");
        queryCommand.setEntityName(em.getEntityName());
        queryCommand.setFields(fields != null && fields.length > 0 ? fields : em.getFieldNames());
        queryCommand.setQueryForList(isArray);
        queryCommand.setWhere(filterGroup);
        queryCommand.setOrderBy(orderBy);
        return metaQuerySqlProvider.generate(queryCommand);
    }
    public <T> BoundSql generatePageQuerySql(QueryCommand queryCommand, Class<T> clazz, boolean isArray, FilterGroup filterGroup, String[] fields) {
        EntityMeta em = metaManager.get(clazz);
        assertNotExtensionEntity(em.getEntityName(), "查询");
        queryCommand.setEntityName(em.getEntityName());
        queryCommand.setFields(fields != null && fields.length > 0 ? fields : em.getFieldNames());
        queryCommand.setQueryForList(isArray);
        queryCommand.setWhere(filterGroup);
        return metaQuerySqlProvider.generate(queryCommand);
    }

    /**
     * 生成模型级 COUNT SQL，用于分页查询时获取总数
     */
    public <T> BoundSql generateCountSql(QueryCommand queryCommand, Class<T> clazz, FilterGroup filterGroup) {
        EntityMeta em = metaManager.get(clazz);
        assertNotExtensionEntity(em.getEntityName(), "查询");
        queryCommand.setEntityName(em.getEntityName());
        queryCommand.setFields(em.getFieldNames());
        queryCommand.setQueryForList(true);
        queryCommand.setWhere(filterGroup);
        String countSql = metaQuerySqlProvider.buildCountSql(queryCommand);
        BoundSql boundSql = metaQuerySqlProvider.generate(queryCommand);
        BoundSql countBoundSql = new BoundSql();
        countBoundSql.setSql(countSql);
        countBoundSql.setParams(boundSql.getParams());
        countBoundSql.setTypes(boundSql.getTypes());
        countBoundSql.setCommand(queryCommand);
        return countBoundSql;
    }
    /**
     * 删除服务
     */
    public BoundSql generateDeleteSql(Class clazz, FilterGroup filterGroup) {
        DeleteCommand deleteCommand = new DeleteCommand();
        EntityMeta em = metaManager.get(clazz);
        assertNotExtensionEntity(em.getEntityName(), "删除");
        deleteCommand.setEntityName(em.getEntityName());
        deleteCommand.setDeleteMode(DeleteCommands.resolve(em, false));
        if (deleteCommand.getDeleteMode() == DeleteMode.LOGIC) {
            DeleteCommands.fillLogicDeleteValues(deleteCommand, em);
        }
        deleteCommand.setWhere(filterGroup);
        return metaDeleteSqlProvider.generate(deleteCommand);
    }

    public BoundSql generateDeleteSql(String entityName, FilterGroup filterGroup) {
        CommandValidator validator = new CommandValidator();
        Assert.isTrue(validator.validateEntity(entityName), validator.getMessage());
        return generateDeleteSql(entityName, filterGroup, validator);
    }

    private BoundSql generateDeleteSql(String entityName, FilterGroup filterGroup, CommandValidator validator) {
        DeleteCommand deleteCommand = new DeleteCommand();
        EntityMeta em = metaManager.getByEntityName(entityName);
        // gql 删除：validateEntity 已拦截扩展实体（含此入口）；联动删除走 DeleteCommand 直构不经此处
        deleteCommand.setEntityName(em.getEntityName());
        deleteCommand.setDeleteMode(DeleteCommands.resolve(em, false));
        if (deleteCommand.getDeleteMode() == DeleteMode.LOGIC) {
            DeleteCommands.fillLogicDeleteValues(deleteCommand, em);
        }
        deleteCommand.setWhere(filterGroup);
        return metaDeleteSqlProvider.generate(deleteCommand);
    }
}