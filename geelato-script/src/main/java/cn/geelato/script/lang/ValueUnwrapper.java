package cn.geelato.script.lang;

import org.graalvm.polyglot.Value;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * polyglot Value 与 Java 类型互转（步骤间接力 $input 与 kit 参数转换共用）。
 */
public final class ValueUnwrapper {

    private static final ThreadLocal<java.util.function.Supplier<ValueConversionVisitor>> VISITORS = new ThreadLocal<>();

    private ValueUnwrapper() {
    }

    /** 为本线程安装可选访问器工厂；关闭时恢复原值，避免线程池复用串扰。 */
    public static cn.geelato.script.core.ScriptThreadScope.Scope withVisitor(
            java.util.function.Supplier<ValueConversionVisitor> factory) {
        var previous = VISITORS.get();
        if (factory == null) {
            VISITORS.remove();
        } else {
            VISITORS.set(factory);
        }
        return () -> {
            if (previous == null) {
                VISITORS.remove();
            } else {
                VISITORS.set(previous);
            }
        };
    }

    /** guest 值 -> Java（List/Map/String/Long/Double/Boolean/null，递归）。 */
    public static Object toJavaObject(Value value) {
        var factory = VISITORS.get();
        return convert(value, factory == null ? null : java.util.Objects.requireNonNull(factory.get()), 0);
    }

    private static Object convert(Value value, ValueConversionVisitor visitor, int depth) {
        if (visitor != null) {
            visitor.enter(value, depth);
        }
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isString()) {
            return value.asString();
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isNumber()) {
            if (value.fitsInLong() && !value.toString().contains(".")) {
                try {
                    return value.asLong();
                } catch (Exception ignored) {
                }
            }
            return value.asDouble();
        }
        if (value.hasArrayElements()) {
            List<Object> list = new ArrayList<>();
            for (long i = 0; i < value.getArraySize(); i++) {
                list.add(convert(value.getArrayElement(i), visitor, depth + 1));
            }
            return list;
        }
        if (value.hasMembers()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (String key : value.getMemberKeys()) {
                if (visitor != null) {
                    visitor.key(key, depth + 1);
                }
                map.put(key, convert(value.getMember(key), visitor, depth + 1));
            }
            return map;
        }
        return value.toString();
    }

    public static Map<String, Object> toMap(Value value) {
        Object o = toJavaObject(value);
        if (o instanceof Map<?, ?> m) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                map.put(String.valueOf(e.getKey()), e.getValue());
            }
            return map;
        }
        return new LinkedHashMap<>();
    }

    public static List<Object> toList(Value value) {
        Object o = toJavaObject(value);
        if (o instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        if (o != null) {
            List<Object> list = new ArrayList<>();
            list.add(o);
            return list;
        }
        return new ArrayList<>();
    }

    public static String toNullableString(Value value) {
        if (value == null || value.isNull()) {
            return null;
        }
        Object o = toJavaObject(value);
        return o == null ? null : String.valueOf(o);
    }
}
