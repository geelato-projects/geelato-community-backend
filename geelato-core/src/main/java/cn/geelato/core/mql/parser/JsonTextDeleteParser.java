package cn.geelato.core.mql.parser;

import cn.geelato.core.SessionCtx;
import cn.geelato.core.mql.command.CommandType;
import cn.geelato.core.mql.command.CommandValidator;
import cn.geelato.core.mql.command.DeleteCommand;
import cn.geelato.core.mql.command.DeleteCommands;
import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.core.mql.parser.keyword.DeleteKeyword;
import cn.geelato.core.mql.spi.support.MqlKeywordExtensionResolver;
import cn.geelato.lang.meta.DeleteMode;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * @author geelato
 * 解析json字符串，并返回参数map
 */
@Slf4j
public class JsonTextDeleteParser extends JsonTextParser {

    private final static String KW_BIZ = "@biz";
    private final static String SUB_ENTITY_FLAG = "~";

    public DeleteCommand parse(String jsonText, SessionCtx sessionCtx) {
        JSONObject jo = JSON.parseObject(jsonText);
        CommandValidator validator = new CommandValidator();
        jo.remove(KW_BIZ);
        var extensions = MqlKeywordExtensionResolver.extract(jo, key -> false, "delete", "");
        String key = jo.keySet().iterator().next();
        DeleteCommand command = parse(sessionCtx, key, jo.getJSONObject(key), validator,
                MqlKeywordExtensionResolver.childPath("", key));
        command.setOperationExtensions(extensions);
        return command;
    }

    private DeleteCommand parse(SessionCtx sessionCtx, String commandName, JSONObject jo, CommandValidator validator,
                                String path) {

        if (!validator.validateEntity(commandName)) {
            logAndThrow(validator.getMessage(), "validateEntity failed: {}", commandName);
        }

        DeleteCommand command = new DeleteCommand();
        command.setEntityName(commandName);
        command.setCommandExtensions(MqlKeywordExtensionResolver.extract(jo,
                key -> DeleteKeyword.fromKey(key) != null, "delete", path));

        FilterGroup fg = new FilterGroup();
        command.setWhere(fg);
        command.setCommandType(CommandType.Delete);
        boolean physicalRequested = peekPhysicalDelete(jo, validator);
        command.setDeleteMode(DeleteCommands.resolve(validator.getEntityMeta(), physicalRequested));
        if (command.getDeleteMode() == DeleteMode.LOGIC) {
            DeleteCommands.fillLogicDeleteValues(command, validator.getEntityMeta());
        }

        jo.keySet().forEach(key -> {
            if (key.startsWith(KEYWORD_FLAG) && StringUtils.hasText(jo.getString(key))) {
                String value = jo.getString(key);
                DeleteKeyword kw = DeleteKeyword.fromKey(key);
                if (kw != null) {
                    kw.handle(jo, key, value, command, validator, fg, commandName);
                } else {
                    validator.appendMessage("[");
                    validator.appendMessage(key);
                    validator.appendMessage("]");
                    validator.appendMessage("不支持;");
                }
            } else if (key.startsWith(SUB_ENTITY_FLAG)) {
                // 解析子实体
                command.getCommands().add(parse(sessionCtx, key.substring(1), jo.getJSONObject(key), validator,
                        MqlKeywordExtensionResolver.childPath(path, key)));
            } else {
                parseWhere(fg, key, jo, validator);
            }
        });

        if (!validator.isSuccess()) {
            logAndThrow(validator.getMessage(), "final validation failed (delete)");
        }
        return command;
    }

    /**
     * 前置识别 @physicalDelete 关键字（true|false），供默认字段填充前确定删除模式；
     * 非法值走 validator 报错链，最终在 parse 尾部统一 logAndThrow。
     */
    private boolean peekPhysicalDelete(JSONObject jo, CommandValidator validator) {
        String value = jo.getString(DeleteKeyword.PHYSICAL_DELETE.getKey());
        if (value == null) {
            return false;
        }
        String normalized = value.trim();
        if ("true".equalsIgnoreCase(normalized)) {
            return true;
        }
        if ("false".equalsIgnoreCase(normalized)) {
            return false;
        }
        validator.appendMessage(String.format("[@physicalDelete]仅支持true|false，当前值[%s];", value));
        return false;
    }




    protected void parseWhere(FilterGroup fg, String key, JSONObject jo, CommandValidator validator) {
        String[] ary = key.split(FILTER_FLAG);
        String field = ary[0];
        validator.validateField(field, "where");
        if (ary.length == 1) {
            fg.addFilter(field, FilterGroup.Operator.eq, jo.getString(key));
        } else if (ary.length == 2) {
            String fn = ary[1];
            if (!FilterGroup.Operator.contains(fn)) {
                validator.appendMessage(String.format("[%s]不支持%s,只支持%s",key,fn,FilterGroup.Operator.getOperatorStrings()));
            } else {
                FilterGroup.Operator operator = FilterGroup.Operator.fromString(fn);
                fg.addFilter(field, operator, jo.getString(key));
            }
        } else {
            throw new JsonParseException();
        }
    }
}
