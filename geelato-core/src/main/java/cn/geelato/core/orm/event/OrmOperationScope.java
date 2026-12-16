package cn.geelato.core.orm.event;

import cn.geelato.core.SessionCtx;
import cn.geelato.core.mql.command.BaseCommand;
import cn.geelato.core.mql.command.CommandBatch;
import cn.geelato.core.mql.command.MqlCommandExtension;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.orm.Dao;
import cn.geelato.core.util.BeansUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 将同一次调用内的 ORM Event 聚合到完整操作边界。事务仍由原调用方拥有。
 * 只有包含扩展且存在支持者时才建立范围；普通 MQL 与原异步监听器路径不变。
 */
public final class OrmOperationScope implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(OrmOperationScope.class);
    private static final ThreadLocal<OrmOperationScope> CURRENT = new ThreadLocal<>();
    private static final OrmOperationScope NOOP = new OrmOperationScope();

    private final OrmOperationScope previous;
    private final Thread owner;
    private final Set<BaseCommand<?>> commands;
    private List<OrmOperationListener.Observation> observations;
    private int pendingCommits;
    private boolean successful;
    private boolean invalid;
    private boolean closed;
    private boolean finished;

    private OrmOperationScope() {
        previous = null;
        owner = null;
        commands = Set.of();
        observations = List.of();
    }

    private OrmOperationScope(Set<BaseCommand<?>> commands, List<OrmOperationListener.Observation> observations) {
        previous = CURRENT.get();
        owner = Thread.currentThread();
        this.commands = commands;
        this.observations = observations;
    }

    public static OrmOperationScope open(String kind, BaseCommand<?> command) {
        return open(kind, List.of(command), false);
    }

    public static OrmOperationScope open(String kind, List<? extends BaseCommand<?>> roots, boolean dryRun) {
        if (dryRun) {
            return NOOP;
        }
        List<MqlCommandExtension> extensions = roots instanceof CommandBatch<?> batch
                ? batch.operationExtensions() : List.of();
        Set<BaseCommand<?>> commands = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean hasExtensions = !extensions.isEmpty();
        for (BaseCommand<?> root : roots) {
            hasExtensions |= collect(root, commands);
        }
        if (!hasExtensions) {
            return NOOP;
        }
        OrmOperationListener.Operation operation = new OrmOperationListener.Operation(kind, roots, extensions);
        List<OrmOperationListener.Observation> observations = new ArrayList<>();
        try {
            for (OrmOperationListener listener : BeansUtils.getBeansOfType(OrmOperationListener.class).values()) {
                if (listener.supports(operation)) {
                    observations.add(java.util.Objects.requireNonNull(listener.prepare(operation), "observation"));
                }
            }
        } catch (RuntimeException ex) {
            observations.forEach(observation -> safe(observation::discarded));
            throw ex;
        }
        if (observations.isEmpty()) {
            return NOOP;
        }
        OrmOperationScope scope = new OrmOperationScope(commands, observations);
        scope.pendingCommits++;
        try {
            EventTransactionSupport.registerCompletion(
                    () -> scope.transactionFinished(true), () -> scope.transactionFinished(false));
        } catch (RuntimeException ex) {
            observations.forEach(observation -> safe(observation::discarded));
            throw ex;
        }
        CURRENT.set(scope);
        return scope;
    }

    private static boolean collect(BaseCommand<?> command, Set<BaseCommand<?>> commands) {
        if (!commands.add(command)) {
            return false;
        }
        boolean found = !command.getCommandExtensions().isEmpty() || !command.getOperationExtensions().isEmpty();
        if (command.getCommands() != null) {
            for (Object child : command.getCommands()) {
                found |= collect((BaseCommand<?>) child, commands);
            }
        }
        return found;
    }

    public boolean isActive() {
        return this != NOOP;
    }

    /** 保持原返回值，不把观察状态混入业务响应。 */
    public <T> T success(T result) {
        if (this != NOOP) {
            successful = true;
        }
        return result;
    }

    static void saved(SaveEventContext context) {
        OrmOperationScope scope = CURRENT.get();
        if (scope != null && scope.commands.contains(context.getCommand())) {
            scope.pendingCommits++;
            context.onCommit(() -> scope.transactionFinished(true));
            context.onRollback(() -> scope.transactionFinished(false));
            scope.observe(observation -> observation.saved(context));
        }
    }

    static void deleted(DeleteEventContext context) {
        OrmOperationScope scope = CURRENT.get();
        if (scope != null && scope.commands.contains(context.getCommand())) {
            scope.pendingCommits++;
            context.onCommit(() -> scope.transactionFinished(true));
            context.onRollback(() -> scope.transactionFinished(false));
            scope.observe(observation -> observation.deleted(context));
        }
    }

    static void queried(QueryEventContext context, Object result) {
        OrmOperationScope scope = CURRENT.get();
        if (scope != null && scope.commands.contains(context.getCommand())) {
            scope.observe(observation -> observation.queried(context, result));
        }
    }

    /**
     * 缓存/分页等逻辑查询的最终 ORM 查询事件，仅发送给本范围观察者。
     * 不向旧 SQL 监听器伪造 SQL 执行，也不因缓存命中补跑数据库。
     */
    public <T> T queryResult(Dao dao, QueryCommand command, BoundSql sql, T result,
                             boolean cacheHit, Long total, int rowCount) {
        if (this != NOOP) {
            QueryEventContext context = new QueryEventContext(dao, new SessionCtx(), sql, command, null);
            context.setLogical(true);
            context.setCacheHit(cacheHit);
            context.setTotal(total);
            context.setRowCount(rowCount);
            context.setSuccess(true);
            observe(observation -> observation.queried(context, result));
        }
        return result;
    }

    private void observe(Consumer<OrmOperationListener.Observation> action) {
        for (OrmOperationListener.Observation observation : observations) {
            try {
                action.accept(observation);
            } catch (RuntimeException ex) {
                invalid = true;
                log.error("ORM 操作观察失败，本次扩展结果作废，不改变已执行的业务结果", ex);
            }
        }
    }

    private void transactionFinished(boolean committed) {
        synchronized (this) {
            pendingCommits--;
            invalid |= !committed;
        }
        finishIfReady();
    }

    private void finishIfReady() {
        List<OrmOperationListener.Observation> ready;
        boolean commit;
        synchronized (this) {
            if (!closed || finished || (successful && !invalid && pendingCommits > 0)) {
                return;
            }
            finished = true;
            commit = successful && !invalid;
            ready = observations;
            observations = List.of();
        }
        for (OrmOperationListener.Observation observation : ready) {
            safe(commit ? observation::afterCommit : observation::discarded);
        }
    }

    private static void safe(Runnable callback) {
        try {
            callback.run();
        } catch (RuntimeException ex) {
            log.error("ORM 操作完成回调失败，不改变业务事务结果", ex);
        }
    }

    @Override
    public void close() {
        if (this == NOOP || closed) {
            return;
        }
        if (Thread.currentThread() != owner || CURRENT.get() != this) {
            throw new IllegalStateException("ORM 操作范围必须在原线程按嵌套顺序关闭");
        }
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
        synchronized (this) {
            closed = true;
        }
        finishIfReady();
    }
}
