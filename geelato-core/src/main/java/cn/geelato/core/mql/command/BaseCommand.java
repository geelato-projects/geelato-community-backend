package cn.geelato.core.mql.command;

import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.utils.StringUtils;
import com.alibaba.fastjson2.annotation.JSONField;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * @author geemeta
 */
@Setter
@Getter
@SuppressWarnings("rawtypes")
public class BaseCommand<E extends BaseCommand> {

    protected BaseCommand<E> parentCommand;
    private Boolean execution;
    protected CommandType commandType;
    protected String connectId;
    // 命令对应实体名称
    protected String entityName;
    // 指定字段
    protected String[] fields;
    // 忽略字段
    protected String[] ignoreFields;
    // 指定条件
    protected FilterGroup where;
    //指定原始where语句
    protected String originalWhere;
    // 指定条件
    protected StringBuilder from = new StringBuilder();
    // 子命令
    protected List<E> commands=new ArrayList<>();
    protected String finalSql;
    // 扩展模型（@ExtensionOf）联动标志：update 影响 0 行时翻转 Insert 重执行（upsert 语义，仅扩展子命令置位）
    private boolean upsertOnZeroUpdate;
    // 本命令树含扩展模型联动子命令（根命令置位；调用方据此决定是否走事务版执行，#子实体 等原有子命令不受影响）
    private boolean hasExtensionCommands;
    private List<MqlCommandExtension> operationExtensions = List.of();
    private List<MqlCommandExtension> commandExtensions = List.of();

    @JsonIgnore
    @JSONField(serialize = false, deserialize = false)
    public List<MqlCommandExtension> getOperationExtensions() {
        return operationExtensions;
    }

    public void setOperationExtensions(List<MqlCommandExtension> extensions) {
        operationExtensions = List.copyOf(extensions);
    }

    @JsonIgnore
    @JSONField(serialize = false, deserialize = false)
    public List<MqlCommandExtension> getCommandExtensions() {
        return commandExtensions;
    }

    public void setCommandExtensions(List<MqlCommandExtension> extensions) {
        commandExtensions = List.copyOf(extensions);
    }

    public boolean hasCommands() {
        return commands != null && !commands.isEmpty();
    }

    public BaseCommand appendFrom(String from) {
        this.from.append(from);
        return this;
    }

    public BaseCommand appendFrom(String tablaName, String alias) {
        this.from.append(tablaName);
        if(!StringUtils.isEmpty(alias)) {
            this.from.append(" ").append(alias);
        }
        return this;
    }

    /**
     * from中是否已join该表
     */
    public boolean hasNotJoin(String alias) {
        return this.from.indexOf(alias) == -1;
    }


}
