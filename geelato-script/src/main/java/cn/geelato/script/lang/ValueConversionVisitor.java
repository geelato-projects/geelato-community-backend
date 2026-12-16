package cn.geelato.script.lang;

import org.graalvm.polyglot.Value;

/** 转换前访问钩子：在容器分配、子节点转换之前检查预算；阈值与错误策略由宿主提供。 */
public interface ValueConversionVisitor {
    void enter(Value value, int depth);
    default void key(String key, int depth) {}
}
