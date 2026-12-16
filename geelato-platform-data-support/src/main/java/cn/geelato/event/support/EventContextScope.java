package cn.geelato.event.support;

import cn.geelato.datasource.DynamicDataSourceHolder;
import cn.geelato.security.SecurityContext;
import org.slf4j.MDC;

/**
 * 任务实际执行线程的上下文作用域：保存旧上下文 → 恢复捕获快照 → 执行 → finally 精确还原旧值。
 * 不依赖 ThreadLocal 自动跨线程传递，也不无条件 clear 调用线程上下文。
 * 数据源路由键只按受信任逻辑标识设置；调用方须在开启事务前使用本作用域。
 */
public final class EventContextScope implements AutoCloseable {

    private final EventContextSnapshot previous;
    private boolean closed;

    private EventContextScope(EventContextSnapshot previous) {
        this.previous = previous;
    }

    /** 在当前线程恢复指定快照；close 时还原恢复前的旧值。 */
    public static EventContextScope restore(EventContextSnapshot snapshot) {
        EventContextSnapshot old = EventContextSnapshot.captureCurrent();
        apply(snapshot);
        return new EventContextScope(old);
    }

    private static void apply(EventContextSnapshot snapshot) {
        SecurityContext.setCurrentUser(snapshot.user());
        SecurityContext.setCurrentTenant(snapshot.tenant());
        SecurityContext.setCurrentApp(snapshot.app());
        SecurityContext.setCurrentPassword(snapshot.password());
        if (snapshot.dataSourceKey() == null) {
            DynamicDataSourceHolder.clearDataSourceKey();
        } else {
            DynamicDataSourceHolder.setDataSourceKey(snapshot.dataSourceKey());
        }
        if (snapshot.mdc().isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(snapshot.mdc());
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        apply(previous);
    }

    /** 供脚本线程作用域等函数式入口使用的便捷包裹。 */
    public static void runWith(EventContextSnapshot snapshot, Runnable action) {
        try (EventContextScope ignored = restore(snapshot)) {
            action.run();
        }
    }
}