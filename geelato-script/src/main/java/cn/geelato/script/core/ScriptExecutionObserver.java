package cn.geelato.script.core;

/**
 * 可选的执行状态观察者。回调可能来自调用线程或执行线程，实现必须线程安全。
 * 取消请求不是退出确认；仅 exited 或 notStarted 可以释放宿主活动计数。
 */
public interface ScriptExecutionObserver {
    default void started() {}
    default void cancellationRequested() {}
    default void exited() {}
    default void notStarted() {}
}
