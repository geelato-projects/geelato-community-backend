package cn.geelato.core.mql.parser;

import cn.geelato.core.GlobalContext;
import cn.geelato.core.SessionCtx;
import cn.geelato.core.mql.command.CommandType;
import cn.geelato.core.mql.command.CommandBatch;
import cn.geelato.core.mql.command.CommandValidator;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.core.mql.parser.keyword.SaveKeyword;
import cn.geelato.core.mql.spi.MqlSaveFieldValueFillContext;
import cn.geelato.core.mql.spi.support.MqlSaveFieldValueFillRuntimeResolver;
import cn.geelato.core.mql.spi.support.MqlKeywordExtensionResolver;
import cn.geelato.core.meta.model.entity.EntityMeta;
import cn.geelato.core.meta.model.field.FieldMeta;
import cn.geelato.core.meta.model.field.FunctionFieldValue;
import cn.geelato.core.meta.model.parser.FunctionParser;
import cn.geelato.core.util.EncryptUtils;
import cn.geelato.utils.DateUtils;
import cn.geelato.utils.UIDGenerator;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 *
 * 解析保存命令所需的 JSON 文本结构，并生成 {@code SaveCommand}。
 *
 * <p>输入 JSON 的通用规则：</p>
 * <ul>
 *   <li>顶层为一个对象；如果包含特殊键 {@code @biz}，会被忽略。</li>
 *   <li>顶层的键为实体名称（例如：{@code user}、{@code sys_org}）。</li>
 *   <li>字段值统一按字符串读取；布尔/状态型字段会进行值规范化。</li>
 *   <li>支持子实体，键以 {@code #} 开头（例如：{@code #address}）。</li>
 *   <li>支持函数表达式字段，按 {@link cn.geelato.core.meta.model.parser.FunctionParser} 规则识别。</li>
 *   <li>主键与强制主键：
 *     <ul>
 *       <li>若请求中包含实体主键字段且有值，并且未设置 {@code forceId}，解析为更新（Update）。</li>
 *       <li>否则解析为插入（Insert）。插入时若存在 {@code forceId}，其值作为主键；否则自动生成。</li>
 *     </ul>
 *   </li>
 *   <li>默认字段填充：插入/更新时会按实体默认字段（如：{@code createAt}、{@code creator}、{@code updater} 等）进行填充。</li>
 *   <li>加密：当开启全局加密选项且列声明为加密时，字段值会进行加密，原始值保留在 {@code originValueMap}。</li>
 * </ul>
 *
 * <p>三种输入场景与结构：</p>
 * <ol>
 *   <li>
 *     单实体保存（对应 {@link #parse(String, cn.geelato.core.SessionCtx)}）：
 *     <pre>
 *     {
 *       "user": {
 *         "id": "U1001",               // 有值且未设置 forceId → Update；否则 Insert
 *         "name": "Alice",
 *         "enabled": "true",            // 布尔/状态型："true"→1，"false"→0
 *         "forceId": "U1001X",          // 仅 Insert 生效，作为主键
 *         "age": "${now()+1}"           // 函数字段示例（由 FunctionParser 解析）
 *         ,"#address": {                  // 子实体（对象）
 *           "city": "Shanghai",
 *           "street": "Nanjing Rd"
 *         }
 *         ,"#roles": [                    // 子实体（数组）
 *           {"code": "admin"},
 *           {"code": "user"}
 *         ]
 *       }
 *     }
 *     </pre>
 *   </li>
 *   <li>
 *     批量保存（对应 {@link #parseBatch(String, cn.geelato.core.SessionCtx)}）：
 *     <pre>
 *     {
 *       "user": [
 *         {"name": "Alice", "enabled": "true"},
 *         {"name": "Bob",   "enabled": "false"}
 *       ]
 *     }
 *     </pre>
 *   </li>
 *   <li>
 *     多实体保存（对应 {@link #parseMulti(String, cn.geelato.core.SessionCtx)}）：
 *     顶层为多个实体键；注意每个值必须是一个 <b>JSON 字符串</b>，其内容为该实体的对象结构。
 *     <pre>
 *     {
 *       "user": "{\"name\":\"Alice\",\"enabled\":\"true\"}",
 *       "dept": "{\"name\":\"R&D\"}"
 *     }
 *     </pre>
 *   </li>
 * </ol>
 *
 * <p>字段解析与行为说明：</p>
 * <ul>
 *   <li>布尔/状态型字段：当字段类型为 {@code boolean/Boolean} 或字段名等于内部状态字段（如删除/启用状态），
 *       字符串 {@code "true"} 映射为 {@code 1}，{@code "false"} 映射为 {@code 0}，其他保留原值。</li>
 *   <li>函数表达式：若值匹配函数语法，则重构为绑定实体名的表达式并以 {@code FunctionFieldValue} 形式保存。</li>
 *   <li>子实体：键以 {@code #} 开头，后续部分为子实体名称；
 *       值可为对象或数组，分别生成一个或多个子 {@code SaveCommand}，并关联到父命令。</li>
 *   <li>更新条件：更新命令的 {@code where} 仅包含主键等于请求值的过滤。</li>
 * </ul>
 *
 * <p>注意：</p>
 * <ul>
 *   <li>所有校验通过 {@code CommandValidator} 进行；字段/实体非法时会收集并抛出校验信息。</li>
 *   <li>默认字段值依赖 {@code SessionCtx}（如用户、租户、组织）与系统时间。</li>
 *   <li>顶层的 {@code @biz} 键（若存在）在解析前会被移除，不参与命令生成。</li>
 * </ul>
 *
 * @author geelato
 */
@Slf4j
public class JsonTextSaveParser extends JsonTextParser {

    private final static String SUB_ENTITY_FLAG = "#";
    private final static String KW_BIZ = "@biz";
    private final static String Force_ID = "forceId";

    /**
     * 日期/时间列归一化的目标格式化器（缓存实例，避免重复编译 pattern）。
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern(DateUtils.DATE);
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern(DateUtils.TIME);
    private static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern(DateUtils.DATETIME);

    /**
     * 解析传入的JSON文本，并返回一个SaveCommand对象。
     * 该方法首先使用JSON.parseObject将传入的JSON文本解析为JSONObject对象。
     * 如果JSONObject中包含KW_BIZ键，则将其移除。
     * 然后，从JSONObject中获取第一个键（即实体名称），并使用该实体名称和对应的JSONObject对象，以及一个CommandValidator对象，
     * 调用另一个parse方法进行解析，最终返回一个SaveCommand对象。
     *
     * @param jsonText   待解析的JSON文本
     * @param sessionCtx 会话上下文对象
     * @return 解析后的SaveCommand对象
     */
    public SaveCommand parse(String jsonText, SessionCtx sessionCtx) {
        JSONObject jo = JSON.parseObject(jsonText);
        CommandValidator validator = new CommandValidator();
        if (jo.containsKey(KW_BIZ)) {
            jo.remove(KW_BIZ);
        }
        var extensions = MqlKeywordExtensionResolver.extract(jo, key -> false, "save", "");
        String entityName = jo.keySet().iterator().next();
        SaveCommand command = parse(sessionCtx, entityName, jo.getJSONObject(entityName), validator,
                "save", MqlKeywordExtensionResolver.childPath("", entityName));
        command.setOperationExtensions(extensions);
        return command;
    }


    public List<SaveCommand> parseBatch(String jsonText, SessionCtx sessionCtx) {
        JSONObject jo = JSON.parseObject(jsonText);
        CommandValidator validator = new CommandValidator();
        if (jo.containsKey(KW_BIZ)) {
            jo.remove(KW_BIZ);
        }
        var extensions = MqlKeywordExtensionResolver.extract(jo, key -> false, "batchSave", "");
        String entityName = jo.keySet().iterator().next();
        return CommandBatch.withExtensions(
                parseBatch(sessionCtx, entityName, jo.getJSONArray(entityName), validator), extensions);
    }

    public List<SaveCommand> parseMulti(String jsonText, SessionCtx sessionCtx) {
        JSONObject jo = JSON.parseObject(jsonText);
        CommandValidator validator = new CommandValidator();
        if (jo.containsKey(KW_BIZ)) {
            jo.remove(KW_BIZ);
        }
        var extensions = MqlKeywordExtensionResolver.extract(jo, key -> false, "multiSave", "");
        return CommandBatch.withExtensions(parseMulti(sessionCtx, jo, validator), extensions);
    }

    private List<SaveCommand> parseMulti(SessionCtx sessionCtx, JSONObject jo, CommandValidator validator) {
        List<SaveCommand> saveCommandList = new ArrayList<>();
        for (String entityName : jo.keySet()) {
            String value = jo.getString(entityName);
            JSONObject o = JSONObject.parseObject(value);
            SaveCommand saveCommand = parse(sessionCtx, entityName, o, validator,
                    "multiSave", MqlKeywordExtensionResolver.childPath("", entityName));
            saveCommandList.add(saveCommand);
        }
        return saveCommandList;
    }

    private List<SaveCommand> parseBatch(SessionCtx sessionCtx, String commandName, JSONArray jsonArray, CommandValidator validator) {
        List<SaveCommand> saveCommandList = new ArrayList<>();
        for (int index = 0; index < jsonArray.size(); index++) {
            SaveCommand saveCommand = parse(sessionCtx, commandName, (JSONObject) jsonArray.get(index), validator,
                    "batchSave", MqlKeywordExtensionResolver.childPath("", commandName) + "/" + index);
            saveCommandList.add(saveCommand);
        }
        return saveCommandList;
    }

    /**
     * 递归解析保存操作命令，里面变更在执行期再解析，不在此解析
     */
    private SaveCommand parse(SessionCtx sessionCtx, String commandName, JSONObject jo, CommandValidator validator,
                              String operation, String path) {
        if (!validator.validateEntity(commandName)) {
            logAndThrow(validator.getMessage(), "validateEntity failed: {}", commandName);
        }
        SaveCommand command = new SaveCommand();
        command.setEntityName(commandName);
        command.setCommandExtensions(MqlKeywordExtensionResolver.extract(jo,
                key -> SaveKeyword.fromKey(key) != null, operation, path));
        EntityMeta entityMeta = metaManager.getByEntityName(commandName);
        Map<String, Object> params = new HashMap<>();
        // 扩展模型（@ExtensionOf）字段分组：从主实体值集中拆出，按扩展实体归集（无绑定时恒空，走原路径）
        Map<EntityMeta, Map<String, Object>> extensionParams = new LinkedHashMap<>();

        jo.keySet().forEach(key -> {
            if (key.startsWith(KEYWORD_FLAG) && StringUtils.hasText(jo.getString(key))) {
                String value = jo.getString(key);
                SaveKeyword kw = SaveKeyword.fromKey(key);
                if (kw != null) {
                    kw.handle(jo, key, value, command, validator, null, commandName);
                } else {
                    validator.appendMessage("[");
                    validator.appendMessage(key);
                    validator.appendMessage("]");
                    validator.appendMessage("不支持;");
                }
            } else if (key.startsWith(SUB_ENTITY_FLAG)) {
                Object sub = jo.get(key);
                CommandValidator subValidator = new CommandValidator();
                if (sub instanceof JSONObject) {
                    SaveCommand subCommand = parse(sessionCtx, key.substring(1), (JSONObject) sub, subValidator,
                            operation, MqlKeywordExtensionResolver.childPath(path, key));
                    subCommand.setParentCommand(command);
                    command.getCommands().add(subCommand);
                } else if (sub instanceof JSONArray) {
                    JSONArray children = (JSONArray) sub;
                    for (int index = 0; index < children.size(); index++) {
                        SaveCommand subCommand = parse(sessionCtx, key.substring(1), (JSONObject) children.get(index), subValidator,
                                operation, MqlKeywordExtensionResolver.childPath(path, key) + "/" + index);
                        subCommand.setParentCommand(command);
                        command.getCommands().add(subCommand);
                    }
                } else {
                    validator.appendMessage(key + "的值应为object或array");
                }
            } else {
                // 扩展模型字段：拆出到所属扩展分组（validateField 已放行），不进主实体 params。
                // 主实体优先：主实体自身的字段（含 id——扩展表也有同名字段）绝不算扩展字段
                EntityMeta extEm = entityMeta.getFieldMeta(key) == null
                        ? metaManager.findExtensionEntity(commandName, key) : null;
                if (extEm != null) {
                    FieldMeta extFm = extEm.getFieldMeta(key);
                    extensionParams.computeIfAbsent(extEm, k -> new LinkedHashMap<>())
                            .put(key, convertExtensionValue(extFm, jo, key));
                    return;
                }
                // fields operate
                validator.validateField(key, "字段");
                FieldMeta fieldMeta = entityMeta.getFieldMeta(key);

                if (FunctionParser.isFunction(jo.getString(key))) {
                    String afterRefaceExpression = FunctionParser.reconstruct(jo.getString(key), entityMeta.getEntityName());
                    params.put(key, new FunctionFieldValue(fieldMeta, afterRefaceExpression));
                } else {
                    if (fieldMeta != null && (boolean.class.equals(fieldMeta.getFieldType())
                            || Boolean.class.equals(fieldMeta.getFieldType())
                            || FN_DEL_STATUS.equals(fieldMeta.getFieldName())
                            || FN_ENABLE_STATUS.equals(fieldMeta.getFieldName())
                    )) {
                        Object o = jo.get(key);
                        if (o instanceof Boolean) {
                            params.put(key, ((Boolean) o) ? 1 : 0);
                        } else if (o instanceof Number) {
                            int n = ((Number) o).intValue();
                            params.put(key, n);
                        } else {
                            String v = jo.getString(key).toLowerCase();
                            params.put(key, "true".equals(v) || "1".equals(v) ? 1 : ("false".equals(v) || "0".equals(v) ? 0 : v));
                        }
                    } else {
                        params.put(key, normalizeDateValueIfNeeded(fieldMeta, jo.getString(key)));
                    }
                }
            }
        });
        if (!validator.isSuccess()) {
            logAndThrow(validator.getMessage(), "final validation failed (save)");
        }
        String[] fields = new String[params.size()];
        params.keySet().toArray(fields);
        String PK = validator.getPK();
        if (validator.hasPK(fields) && StringUtils.hasText(jo.getString(PK))
                && !StringUtils.hasText(jo.getString(Force_ID))) {
            generateUpdateCommand(sessionCtx, jo.getString(PK), PK,command, params);
        } else {
            generateInsertCommand(sessionCtx, commandName, command, params, PK);
        }
        if (!extensionParams.isEmpty()) {
            // 扩展模型联动子命令：CommandType 跟随主命令，关联列直接用已确定的主键值（字面量，不经 $parent 表达式）
            buildExtensionSubCommands(sessionCtx, command, extensionParams);
        }
        if(GlobalContext.getColumnEncryptOption()){
            EncryptInner(command, entityMeta);
        }
        return command;
    }

    /**
     * 扩展模型（@ExtensionOf）联动子命令：主实体有扩展绑定且提交了扩展字段时，
     * 按扩展实体生成子 SaveCommand 挂到主命令（复用 #子实体 的命令树结构）。
     * Insert：默认值 + 扩展列 + 关联列=主键值（外键列模式下扩展自身主键补生成）；
     * Update：where 关联列=主键值，set 为扩展列；均走与主命令同款 filler 填充——
     * 扩展表自身的审计列（create_at/update_at/creator 等）由 filler 维护，
     * 这些与主实体重名的字段归主实体管辖，不参与读合并输出。
     * 子命令标记 upsertOnZeroUpdate——update 影响 0 行时翻转 Insert（Dao.save 内实现）。
     */
    private void buildExtensionSubCommands(SessionCtx sessionCtx, SaveCommand command, Map<EntityMeta, Map<String, Object>> extensionParams) {
        String mainId = command.getPK();
        boolean isUpdate = command.getCommandType() == CommandType.Update;
        for (Map.Entry<EntityMeta, Map<String, Object>> entry : extensionParams.entrySet()) {
            EntityMeta extEm = entry.getKey();
            // 扩展侧关联字段：joinColumn 归一化为列名，反查字段名
            FieldMeta joinField = extEm.getFieldMetaByColumn(extEm.getExtensionJoinColumn());
            String joinFieldName = joinField != null ? joinField.getFieldName() : extEm.getExtensionJoinColumn();
            boolean sharedPk = extEm.getId() != null && joinFieldName.equals(extEm.getId().getFieldName());

            SaveCommand sub = new SaveCommand();
            sub.setEntityName(extEm.getEntityName());
            sub.setParentCommand(command);
            sub.setCommandType(command.getCommandType());
            sub.setUpsertOnZeroUpdate(true);
            Map<String, Object> subValues;
            if (isUpdate) {
                subValues = new LinkedHashMap<>(entry.getValue());
                FilterGroup fg = new FilterGroup();
                fg.addFilter(joinFieldName, mainId);
                sub.setWhere(fg);
            } else {
                Map<String, Object> defaultEntityMap = metaManager.newDefaultEntityMap(extEm.getEntityName());
                subValues = new LinkedHashMap<>(defaultEntityMap);
                subValues.putAll(entry.getValue());
                subValues.put(joinFieldName, mainId);
                if (!sharedPk && extEm.getId() != null && !subValues.containsKey(extEm.getId().getFieldName())) {
                    // 外键列模式：扩展自身主键未随提交（归主实体管辖），补生成
                    subValues.put(extEm.getId().getFieldName(), UIDGenerator.generate());
                }
            }
            MqlSaveFieldValueFillRuntimeResolver.fillIfAvailable(new MqlSaveFieldValueFillContext(
                    extEm.getEntityName(),
                    sub.getCommandType(),
                    extEm,
                    metaManager.newDefaultEntityMap(extEm.getEntityName()),
                    subValues,
                    sessionCtx
            ));
            String[] subFields = new String[subValues.size()];
            subValues.keySet().toArray(subFields);
            sub.setFields(subFields);
            sub.setValueMap(subValues);
            // 共享主键模式下关联列即扩展主键，PK 对齐主键值
            if (sharedPk) {
                sub.setPK(mainId);
            }
            command.getCommands().add(sub);
        }
        command.setHasExtensionCommands(true);
    }

    /** 扩展字段值转换：与主实体字段同款规则（boolean/状态列数字化、日期归一化） */
    private Object convertExtensionValue(FieldMeta extFm, JSONObject jo, String key) {
        if (extFm != null && (boolean.class.equals(extFm.getFieldType())
                || Boolean.class.equals(extFm.getFieldType())
                || FN_DEL_STATUS.equals(extFm.getFieldName())
                || FN_ENABLE_STATUS.equals(extFm.getFieldName())
        )) {
            Object o = jo.get(key);
            if (o instanceof Boolean) {
                return ((Boolean) o) ? 1 : 0;
            } else if (o instanceof Number) {
                return ((Number) o).intValue();
            }
            String v = jo.getString(key).toLowerCase();
            return "true".equals(v) || "1".equals(v) ? 1 : ("false".equals(v) || "0".equals(v) ? 0 : v);
        }
        return normalizeDateValueIfNeeded(extFm, jo.getString(key));
    }

    private void generateInsertCommand(SessionCtx sessionCtx, String commandName, SaveCommand command, Map<String, Object> params, String PK) {
        command.setCommandType(CommandType.Insert);
        EntityMeta entityMeta = metaManager.getByEntityName(commandName);
        Map<String, Object> defaultEntityMap = metaManager.newDefaultEntityMap(commandName);
        Map<String, Object> entityMap = new HashMap<>(defaultEntityMap);
        if (params.containsKey(Force_ID)) {
            entityMap.put(PK, params.get(Force_ID));
            params.remove(Force_ID);
        } else {
            entityMap.put(PK, UIDGenerator.generate());
            params.remove(PK);
        }
        entityMap.putAll(params);
        MqlSaveFieldValueFillRuntimeResolver.fillIfAvailable(new MqlSaveFieldValueFillContext(
                commandName,
                CommandType.Insert,
                entityMeta,
                defaultEntityMap,
                entityMap,
                sessionCtx
        ));
        String[] insertFields = new String[entityMap.size()];
        entityMap.keySet().toArray(insertFields);
        command.setFields(insertFields);
        command.setValueMap(entityMap);
        command.setPK(entityMap.get(PK).toString());
    }

    private void generateUpdateCommand(SessionCtx sessionCtx, String  pkValue, String pkKey, SaveCommand command, Map<String, Object> params) {
        FilterGroup fg = new FilterGroup();
        fg.addFilter(pkKey ,pkValue);
        command.setWhere(fg);
        command.setCommandType(CommandType.Update);
        params.remove(pkValue);
        MqlSaveFieldValueFillRuntimeResolver.fillIfAvailable(new MqlSaveFieldValueFillContext(
                command.getEntityName(),
                CommandType.Update,
                metaManager.getByEntityName(command.getEntityName()),
                metaManager.newDefaultEntityMap(command.getEntityName()),
                params,
                sessionCtx
        ));
        String[] updateFields = new String[params.size()];
        params.keySet().toArray(updateFields);
        command.setFields(updateFields);
        command.setValueMap(params);
        command.setPK(pkValue);
    }

    /**
     * 若字段为日期/时间类型列，则将其字符串值归一化为数据库可识别的格式，
     * 以兼容前端传入的 ISO-8601（如 {@code 2026-07-22T07:28:39.818+00:00}）等格式。
     * 非时间类型列、无字段元数据或无法解析时原样返回。
     *
     * @param fieldMeta 字段元数据
     * @param value     原始字符串值
     * @return 归一化后的值
     */
    private Object normalizeDateValueIfNeeded(FieldMeta fieldMeta, String value) {
        if (fieldMeta == null || fieldMeta.getColumnMeta() == null || value == null) {
            return value;
        }
        // 零分配的类型快速判断：非日期/时间类型列直接返回
        DateTimeFormatter formatter = temporalFormatterOf(fieldMeta.getColumnMeta().getDataType());
        if (formatter == null) {
            return value;
        }
        LocalDateTime ldt = DateUtils.parseFlexible(value);
        return ldt == null ? value : ldt.format(formatter);
    }

    /**
     * 根据列数据类型返回对应的目标格式化器（缓存实例，{@code equalsIgnoreCase} 零字符串分配）。
     *
     * @param columnDataType 列数据类型（如 date/time/datetime/timestamp）
     * @return 日期/时间类型返回对应格式化器，否则 {@code null}
     */
    private static DateTimeFormatter temporalFormatterOf(String columnDataType) {
        if (columnDataType == null) {
            return null;
        }
        if (columnDataType.equalsIgnoreCase("datetime") || columnDataType.equalsIgnoreCase("timestamp")) {
            return DATETIME_FORMATTER;
        }
        if (columnDataType.equalsIgnoreCase("date")) {
            return DATE_FORMATTER;
        }
        if (columnDataType.equalsIgnoreCase("time")) {
            return TIME_FORMATTER;
        }
        return null;
    }

    private static void EncryptInner(SaveCommand command, EntityMeta entityMeta) {
        Map<String, Object> originValueMap = command.getValueMap();
        command.setOriginValueMap(originValueMap);
        Map<String, Object> newValueMap = new HashMap<>();
        for (Map.Entry<String, Object> entry : command.getValueMap().entrySet()) {
            boolean isEncrypt = entityMeta.getFieldMeta(entry.getKey()).getColumnMeta().isEncrypted();
            if (isEncrypt && entry.getValue() != null) {
                newValueMap.put(entry.getKey(), EncryptUtils.encrypt(entry.getValue().toString()));
            } else {
                newValueMap.put(entry.getKey(), entry.getValue());
            }
        }
        command.setValueMap(newValueMap);
    }
}
