package cn.geelato.script.core;

/** 可选的实际脚本线程作用域；实现方负责嵌套恢复，不得传播其他线程的事务资源。 */
@FunctionalInterface
public interface ScriptThreadScope {
    Scope open();

    @FunctionalInterface
    interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
