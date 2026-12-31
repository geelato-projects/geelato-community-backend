package cn.geelato.core.meta.model.entity;


import cn.geelato.core.enums.ColumnEncryptedEnum;
import cn.geelato.core.meta.DictDataSource;
import cn.geelato.core.meta.EntityCacheType;
import cn.geelato.lang.meta.DeleteMode;
import cn.geelato.core.meta.model.field.FieldMeta;
import cn.geelato.core.meta.model.field.SimpleFieldMeta;
import cn.geelato.core.meta.model.view.ViewMeta;
import lombok.Getter;
import lombok.Setter;
import org.springframework.util.Assert;

import java.util.*;


@SuppressWarnings("rawtypes")
public class EntityMeta {

    @Setter
    @Getter
    private String entityName;
    @Setter
    @Getter
    private String entityTitle;
    @Setter
    @Getter
    private Class classType;
    @Setter
    @Getter
    private ColumnEncryptedEnum.EntityType entityType;
    @Setter
    @Getter
    private String catalog = "none";
    @Getter
    private FieldMeta id;
    @Setter
    @Getter
    private TableMeta tableMeta;
    @Getter
    @Setter
    private String tableAlias;
    @Getter
    private String[] fieldNames;
    @Getter
    private Collection<FieldMeta> fieldMetas;
    @Setter
    @Getter
    private Collection<ViewMeta> viewMetas;
    @Getter
    private Collection<TableForeign> tableForeigns;
    @Getter
    @Setter
    private Collection<TableCheck> tableChecks;
    @Getter
    @Setter
    private Map<String, DictDataSource> dictDataSourceMap;
    // 冗余，用于快速获取列信息
    private LinkedHashMap<String, FieldMeta> fieldMetaMap;
    // 冗余，用于快速获取列元数据，json格式，用于对外展示，过滤掉了一些数据库字段
    private LinkedHashMap<String, SimpleFieldMeta> simpleFieldMetaMap;
    // 冗余，用于快速获取外键关系
    @Getter
    private final Map<String, TableForeign> tableForeignsMap = new HashMap<>();
    // 不更新的字段
    private final Map<String, Boolean> ignoreUpdateFieldMap;
    // 加密列名,懒计算一次
    private transient volatile Set<String> encryptedColumnNames;
    // JSON 列字段名+列名集合,懒计算一次;字段集合变更后重算
    private transient volatile Set<String> jsonFieldKeys;

    @Setter
    @Getter
    private Boolean versionControl=false;

    /**
     * 删除模式（实体级配置，来自 @Entity(deleteMode)）。
     * <p>
     * AUTO 表示未显式指定，删除时跟随全局默认（GlobalContext.getDefaultDeleteMode，环境变量 GEELATO_DELETE_MODE 类加载时读取一次固化）；
     * 最终解析收敛在 DeleteCommands.resolve，
     * 优先级：调用级显式（MetaFactory.physicalDelete(...)/MQL @physicalDelete）＞ 实体级 ＞ 全局默认。
     */
    @Setter
    @Getter
    private DeleteMode deleteMode = DeleteMode.AUTO;

    // 扩展模型自描述（@ExtensionOf）：本实体是 extensionOfEntityName 实体的 1:1 扩展
    @Setter
    @Getter
    private String extensionOfEntityName;
    @Setter
    @Getter
    private String extensionJoinColumn;

    @Setter
    private EntityCacheType cacheType;
    public EntityMeta() {
        ignoreUpdateFieldMap = new HashMap<>();
        ignoreUpdateFieldMap.put("create_at", true);
        ignoreUpdateFieldMap.put("createAt", true);
        ignoreUpdateFieldMap.put("creator", true);
    }

    public void setId(FieldMeta id) {
        this.id = id;
        if (id != null) {
            ignoreUpdateFieldMap.put(id.getFieldName(), true);
        }
    }

    public void setFieldMetas(Collection<FieldMeta> fieldMetas) {
        if (fieldMetas == null) {
            return;
        }
        this.encryptedColumnNames = null;
        this.jsonFieldKeys = null;
        FieldMeta idMeta = null;
        FieldMeta titleMeta = null;
        FieldMeta nameMeta = null;
        FieldMeta createAtMeta = null;
        FieldMeta creatorMeta = null;
        FieldMeta creatorNameMeta = null;
        FieldMeta updateAtMeta = null;
        FieldMeta updaterMeta = null;
        FieldMeta updaterNameMeta = null;
        FieldMeta delStatusMeta = null;
        FieldMeta seqNoMeta = null;
        FieldMeta descriptionMeta = null;
        Collection<FieldMeta> nonSpecialFiledMetas = new ArrayList<>();

        for (FieldMeta fm : fieldMetas) {
            switch (fm.getColumnName()) {
                case "id":
                    idMeta = fm;
                    break;
                case "title":
                    titleMeta = fm;
                    break;
                case "name":
                    nameMeta = fm;
                    break;
                case "seq_no":
                    seqNoMeta = fm;
                    break;
                case "del_status":
                    delStatusMeta = fm;
                    break;
                case "description":
                    descriptionMeta = fm;
                    break;
                case "create_at":
                    createAtMeta = fm;
                    break;
                case "creator":
                    creatorMeta = fm;
                    break;
                case "creator_name":
                    creatorNameMeta = fm;
                    break;
                case "update_at":
                    updateAtMeta = fm;
                    break;
                case "updater":
                    updaterMeta = fm;
                    break;
                case "updater_name":
                    updaterNameMeta = fm;
                    break;
                default:
                    nonSpecialFiledMetas.add(fm);
            }
        }

        if (fieldMetaMap == null) {
            fieldMetaMap = new LinkedHashMap<>(fieldMetas.size());
        }
        if (simpleFieldMetaMap == null) {
            simpleFieldMetaMap = new LinkedHashMap<>(fieldMetas.size());
        }
        // 这里不初始具体的size，后续程序需依据动态增加的size进行设值
        this.fieldMetas = new ArrayList<>();
        this.fieldNames = new String[fieldMetas.size()];
        int index = 0;
        // 先排前面的几个常用字段
        index = addToThisFieldMetasIfNotNull(idMeta, index);
        index = addToThisFieldMetasIfNotNull(titleMeta, index);
        index = addToThisFieldMetasIfNotNull(nameMeta, index);
        // 再排业务字段
        for (FieldMeta fm : nonSpecialFiledMetas) {
            this.fieldMetas.add(fm);
            fieldMetaMap.put(fm.getFieldName(), fm);
            this.fieldNames[index++] = fm.getFieldName();
            simpleFieldMetaMap.put(fm.getFieldName(), getSimpleFiledMeta(fm));
        }
        // 最后排其它常用字段
        index = addToThisFieldMetasIfNotNull(seqNoMeta, index);
        index = addToThisFieldMetasIfNotNull(descriptionMeta, index);
        index = addToThisFieldMetasIfNotNull(delStatusMeta, index);
        index = addToThisFieldMetasIfNotNull(createAtMeta, index);
        index = addToThisFieldMetasIfNotNull(creatorMeta, index);
        index = addToThisFieldMetasIfNotNull(creatorNameMeta, index);
        index = addToThisFieldMetasIfNotNull(updateAtMeta, index);
        index = addToThisFieldMetasIfNotNull(updaterMeta, index);
        index = addToThisFieldMetasIfNotNull(updaterNameMeta, index);
    }

    private int addToThisFieldMetasIfNotNull(FieldMeta fm, int index) {
        if (fm != null) {
            this.fieldMetas.add(fm);
            fieldMetaMap.put(fm.getFieldName(), fm);
            this.fieldNames[index] = fm.getFieldName();
            simpleFieldMetaMap.put(fm.getFieldName(), getSimpleFiledMeta(fm));
            return index + 1;
        }
        return index;
    }

    private SimpleFieldMeta getSimpleFiledMeta(FieldMeta fm) {
        SimpleFieldMeta meta = new SimpleFieldMeta();
        meta.setName(fm.getFieldName());
        meta.setType(fm.getFieldType() == null ? Object.class.getSimpleName() : fm.getFieldType().getSimpleName());
        meta.setTitle(fm.getColumnMeta().getTitle());
        meta.setComment(fm.getColumnMeta().getComment());
        meta.setNullable(fm.getColumnMeta().isNullable());
        meta.setCharMaxLength(fm.getColumnMeta().getCharMaxLength());
        meta.setPrecision(fm.getColumnMeta().getNumericPrecision());
        meta.setScale(fm.getColumnMeta().getNumericScale());
        meta.setDefaultValue(fm.getColumnMeta().getDefaultValue());
        meta.setSelectType(fm.getColumnMeta().getSelectType());
        meta.setTypeExtra(fm.getColumnMeta().getTypeExtra());
        meta.setExtraValue(fm.getColumnMeta().getExtraValue());
        meta.setExtraMap(fm.getColumnMeta().getExtraMap());
        return meta;
    }

    /** 该实体的全部加密列名,懒计算一次;字段集合变更(setFieldMetas)后重算 */
    public Set<String> getEncryptedColumnNames() {
        Set<String> cached = encryptedColumnNames;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (encryptedColumnNames == null) {
                Set<String> names = new HashSet<>();
                if (fieldMetas != null) {
                    for (FieldMeta fm : fieldMetas) {
                        if (fm.getColumnMeta() != null && fm.getColumnMeta().isEncrypted()
                                && fm.getColumnName() != null) {
                            names.add(fm.getColumnName());
                        }
                    }
                }
                encryptedColumnNames = names.isEmpty() ? Set.of() : Collections.unmodifiableSet(names);
            }
            return encryptedColumnNames;
        }
    }

    /**
     * 该实体所有 JSON 类型字段的键集合（同时包含 fieldName 和 columnName），懒计算一次。
     * 用于 Dao.convert 快速判定某列是否需要 JSON 解析，避免逐行逐列查 FieldMeta。
     */
    public Set<String> getJsonFieldKeys() {
        Set<String> cached = jsonFieldKeys;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (jsonFieldKeys == null) {
                Set<String> keys = new HashSet<>();
                if (fieldMetas != null) {
                    for (FieldMeta fm : fieldMetas) {
                        if (fm.getColumnMeta() != null
                                && "JSON".equalsIgnoreCase(fm.getColumnMeta().getDataType())) {
                            if (fm.getFieldName() != null) keys.add(fm.getFieldName());
                            if (fm.getColumnName() != null) keys.add(fm.getColumnName());
                        }
                    }
                }
                jsonFieldKeys = keys.isEmpty() ? Set.of() : Collections.unmodifiableSet(keys);
            }
            return jsonFieldKeys;
        }
    }

    /** cache_type 以 TableMeta(dev_table 设计器配置)为准,实时读取 */
    public EntityCacheType getCacheType() {
        if (tableMeta == null || tableMeta.getCacheType() == null) {
            return null;
        }
        return EntityCacheType.fromStringIgnoreCase(tableMeta.getCacheType());
    }

    /** 查询结果缓存门控:cache_type ∈ {BackEnd, BackEndAndFrontEnd} */
    public boolean isBackEndCacheEnabled() {
        EntityCacheType type = getCacheType();
        return type != null && type.backEndEnabled();
    }

    public String getTableName() {
        return tableMeta.getTableName();
    }

    public String getTableSchema() {
        return tableMeta.getTableSchema();
    }

    public String getColumnName(String fieldName) {
        FieldMeta fm = getFieldMeta(fieldName);
        Assert.notNull(fm, "获取不到元数据，fieldName：" + fieldName);
        return getFieldMeta(fieldName).getColumnName();
    }

    public FieldMeta getFieldMeta(String fieldName) {
        return fieldMetaMap.get(fieldName);
    }

    public FieldMeta[] getFieldMetas(String[] fieldNames) {
        FieldMeta[] fieldMetas = new FieldMeta[fieldNames.length];
        for (int i = 0; i < fieldNames.length; i++) {
            fieldMetas[i] = fieldMetaMap.get(fieldNames[i]);
        }
        return fieldMetas;
    }

    /**
     * 过滤掉数据库表名等信息，用于对外发布元数据服务的字段信息
     *
     * @param fieldNames 指定需获取元数据的字段
     */
    public SimpleFieldMeta[] getSimpleFieldMetas(String[] fieldNames) {
        SimpleFieldMeta[] metas = new SimpleFieldMeta[fieldNames.length];
        for (int i = 0; i < fieldNames.length; i++) {
            metas[i] = simpleFieldMetaMap.get(fieldNames[i]);
        }
        return metas;
    }

    /**.
     * 过滤掉数据库表名等信息，用于对外发布元数据服务的字段信息
     */
    public Collection<SimpleFieldMeta> getAllSimpleFieldMetas() {
        return simpleFieldMetaMap.values();
    }

    public boolean containsField(String fieldName) {
        return fieldMetaMap.containsKey(fieldName);
    }

    public FieldMeta getFieldMetaByColumn(String columnName) {
        if (this.fieldMetas == null || this.fieldMetas.isEmpty()) {
            throw new RuntimeException("FieldMetas is Null");
        }
        for (FieldMeta fm : fieldMetas) {
            if (fm.getColumnName().equals(columnName)) {
                return fm;
            }
        }
        String entity = this.getEntityName();
        String table = this.getTableMeta() != null ? this.getTableMeta().getTableName() : "";
        throw new RuntimeException("unfound FieldMeta, entity=" + entity + ", table=" + table + ", column=" + columnName);
    }

    public boolean isIgnoreUpdateField(String field) {
        return ignoreUpdateFieldMap.containsKey(field);
    }

    public void setTableForeigns(Collection<TableForeign> tableForeigns) {
        this.tableForeigns = tableForeigns;
        for (TableForeign t : tableForeigns) {
            tableForeignsMap.put(t.getForeignTable(), t);
        }
    }

    public ViewMeta getViewMeta(String viewName) {
        if (this.viewMetas == null || this.viewMetas.isEmpty()) {
            return null;
        }
        for (ViewMeta vm : viewMetas) {
            if (vm.getViewName().equals(viewName)) {
                return vm;
            }
        }
        return null;
    }

}
