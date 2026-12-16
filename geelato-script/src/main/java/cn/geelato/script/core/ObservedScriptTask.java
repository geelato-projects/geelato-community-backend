package cn.geelato.script.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

/** 实际线程与 Future 完成分开计数；取消尚未开始的任务也只终结一次。 */
final class ObservedScriptTask extends FutureTask<Object> {
    private static final Logger log = LoggerFactory.getLogger(ObservedScriptTask.class);
    private final AtomicInteger phase = new AtomicInteger();
    private final ScriptExecutionObserver observer;

    ObservedScriptTask(Callable<Object> action, ScriptExecutionObserver observer) {
        super(action);
        this.observer = observer;
    }

    @Override
    public void run() {
        if (!phase.compareAndSet(0, 1)) {
            return;
        }
        notifyObserver(ScriptExecutionObserver::started);
        try {
            super.run();
        } finally {
            phase.set(2);
            notifyObserver(ScriptExecutionObserver::exited);
        }
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        notifyObserver(ScriptExecutionObserver::cancellationRequested);
        return super.cancel(mayInterruptIfRunning);
    }

    @Override
    protected void done() {
        if (phase.compareAndSet(0, 2)) {
            notifyObserver(ScriptExecutionObserver::notStarted);
        }
    }

    private void notifyObserver(java.util.function.Consumer<ScriptExecutionObserver> callback) {
        if (observer != null) {
            try {
                callback.accept(observer);
            } catch (RuntimeException ex) {
                log.error("脚本执行状态观察失败", ex);
            }
        }
    }
}
