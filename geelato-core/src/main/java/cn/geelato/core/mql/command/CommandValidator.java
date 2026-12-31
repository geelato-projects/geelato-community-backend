package cn.geelato.core.mql.command;

import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.EntityMeta;
import cn.geelato.core.meta.model.entity.TableForeign;
import lombok.Getter;
import org.springframework.util.Assert;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author geemeta
 */
public class CommandValidator {
    private final MetaManager metaManager = MetaManager.singleInstance();
    @Getter
    private EntityMeta entityMeta = null;
    private String validateEntityName = null;
    private final StringBuilder message = new StringBuilder();

    public boolean validateEntity(String entityName) {
        this.validateEntityName = entityName;
        if (!metaManager.containsEntity(entityName)) {
            message.append("不存在该实体。");
            return false;
        }
        // 扩展模型（@ExtensionOf）不可作为独立实体读写——这是与外键目标的本质区别：
        // 扩展表无独立生命周期，只能随主实体联动读写；独立写会产生孤儿扩展行、破坏 1:1 完整性
        if (metaManager.isExtensionEntity(entityName)) {
            EntityMeta em = metaManager.getByEntityName(entityName);
            message.append("实体 ").append(entityName).append(" 是 ")
                    .append(em.getExtensionOfEntityName())
                    .append(" 的扩展模型（@ExtensionOf），不支持独立读写，请通过主实体操作。");
            return false;
        }
        this.entityMeta = metaManager.getByEntityName(entityName);
        return true;
    }

    public void validateField(String field, String fieldDescription) {
        Assert.notNull(entityMeta, "需先validateEntity，确保已有实体信息，才能进一步验证字段。");
        Matcher m = Pattern.compile("^ref\\(\\s*([^)]+)\\s*\\)$").matcher(field);
        if (m.matches()) {
            String inner = m.group(1).trim();
            String main = inner;
            int idx = inner.indexOf("->");
            if (idx >= 0) {
                main = inner.substring(0, idx).trim();
            }
            if (!entityMeta.containsField(main)) {
                message.append("[");
                message.append(fieldDescription);
                message.append("]");
                message.append("不存在");
                message.append(main);
                message.append("；");
                return;
            }
            String col = entityMeta.getColumnName(main);
            boolean isForeign = false;
            if (entityMeta.getTableForeigns() != null) {
                for (TableForeign tf : entityMeta.getTableForeigns()) {
                    if (tf.getEnableStatus() == 1 && col.equalsIgnoreCase(tf.getMainTableCol())) {
                        isForeign = true;
                        break;
                    }
                }
            }
            if (!isForeign) {
                message.append("[");
                message.append(fieldDescription);
                message.append("]");
                message.append(main);
                message.append("不是外键；");
                return;
            }
            return;
        }
        if (!entityMeta.containsField(field) && !isExtensionField(field) && !"*".equals(field) && !"forceId".equals(field)) {
            message.append("[");
            message.append(fieldDescription);
            message.append("]");
            message.append("不存在");
            message.append(field);
            message.append("；");
        }
    }

    public void validateField(String[] fields, String fieldDescription) {
        Assert.notNull(fields, "待验证的字段数组不能为空。");
        for (String field : fields) {
            validateField(field, fieldDescription);
        }
    }

    public boolean isSuccess() {
        return message.isEmpty();
    }

    public String getMessage() {
        if (!isSuccess() && validateEntityName != null) {
            StringBuilder sb = new StringBuilder();
            sb.append("验证实体");
            sb.append(validateEntityName);
            sb.append("：");
            sb.append(message);
            return sb.toString();
        }
        return message.toString();
    }

    public void appendMessage(String message) {
        this.message.append(message);
    }

    public String getPK() {
        return entityMeta.getId().getFieldName();
    }

    public String getColumnName(String fieldName) {
        if (entityMeta.containsField(fieldName)) {
            return entityMeta.getFieldMeta(fieldName).getColumnName();
        }
        // 扩展模型字段：翻译为扩展实体的列名
        EntityMeta extEm = metaManager.findExtensionEntity(entityMeta.getEntityName(), fieldName);
        if (extEm != null && extEm.getFieldMeta(fieldName) != null) {
            return extEm.getFieldMeta(fieldName).getColumnName();
        }
        return fieldName;
    }

    /** 主实体的扩展绑定字段（ref() 分支不适用——扩展字段不是外键，由普通字段分支放行） */
    private boolean isExtensionField(String fieldName) {
        return metaManager.findExtensionEntity(entityMeta.getEntityName(), fieldName) != null;
    }

    /**
     * 从fields中查询主健
     *
     */
    public boolean hasPK(String[] fields) {
        String name = entityMeta.getId().getFieldName();
        return Arrays.asList(fields).contains(name);
    }

    /**
     * 实体是否有公共字段，如update_at
     *
     */
    public boolean hasKeyField(String field) {
        return entityMeta.containsField(field)&&!"*".equals(field);
    }
}
