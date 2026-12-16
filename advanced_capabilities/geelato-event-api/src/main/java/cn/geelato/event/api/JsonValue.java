package cn.geelato.event.api;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 契约值的防御性拷贝；不接受任意 Java 对象、循环引用或非有限数。 */
public final class JsonValue {
    private JsonValue() {}

    public static Object freeze(Object value) {
        return freeze(value, new IdentityHashMap<>(), 0);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Map<String, Object> value) {
        return value == null ? Map.of() : (Map<String, Object>) freeze(value);
    }

    private static Object freeze(Object value, IdentityHashMap<Object, Boolean> path, int depth) {
        if (depth > 128) {
            throw new IllegalArgumentException("JSON 契约嵌套过深");
        }
        if (value == null || value instanceof String || value instanceof Boolean
                || value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof BigInteger || value instanceof BigDecimal) {
            return value;
        }
        if (value instanceof Double d && Double.isFinite(d)) {
            return value;
        }
        if (value instanceof Float f && Float.isFinite(f)) {
            return value;
        }
        if (path.put(value, Boolean.TRUE) != null) {
            throw new IllegalArgumentException("JSON 契约不能包含循环引用");
        }
        try {
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!(entry.getKey() instanceof String key)) {
                        throw new IllegalArgumentException("JSON 对象键必须是字符串");
                    }
                    copy.put(key, freeze(entry.getValue(), path, depth + 1));
                }
                return Collections.unmodifiableMap(copy);
            }
            if (value instanceof List<?> list) {
                List<Object> copy = new ArrayList<>(list.size());
                for (Object item : list) {
                    copy.add(freeze(item, path, depth + 1));
                }
                return Collections.unmodifiableList(copy);
            }
            throw new IllegalArgumentException("不是可移植的 JSON 值：" + value.getClass().getName());
        } finally {
            path.remove(value);
        }
    }
}
