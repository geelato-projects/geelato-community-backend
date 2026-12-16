package cn.geelato.core.mql.command;

import java.util.Objects;

/** 非数据命令元信息，不参与字段、SQL、过滤条件或查询缓存签名。 */
public record MqlCommandExtension(String keyword, String sourcePath, Object value) {
    public MqlCommandExtension {
        Objects.requireNonNull(keyword, "keyword");
        Objects.requireNonNull(sourcePath, "sourcePath");
        Objects.requireNonNull(value, "value");
    }
}
