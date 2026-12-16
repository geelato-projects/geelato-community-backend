package cn.geelato.script.core;

import cn.geelato.script.kit.MqlOperationExecutor;
import cn.geelato.script.kit.builtin.MqlKit;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** 通用可选钩子的回归，不装配事件商业实现。 */
class ScriptOptionalHooksTest {
    @Test
    void scopeCoversKitParsingAndConversionThenRestoresReusedThread() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        ThreadLocal<String> identity = new ThreadLocal<>();
        pool.submit(() -> identity.set("original")).get();
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger visits = new AtomicInteger();
        AtomicReference<Thread> executionThread = new AtomicReference<>();
        DefaultScriptEngine engine = new ScriptEngineBuilder().workerExecutor(pool, false)
                .daoSupplier(() -> null)
                .registerScoped("mql", MqlKit.class, ctx -> new MqlKit(ctx, (request, context) -> {
                    assertEquals("scoped", identity.get());
                    assertEquals(MqlOperationExecutor.Operation.LIST, request.operation());
                    assertTrue(context.isDaoDryRun());
                    calls.incrementAndGet();
                    return Map.of("data", List.of(Map.of("id", "a")), "total", 1);
                })).build();
        try {
            ScriptResult result = engine.execute(ScriptExecution.builder()
                    .content("return $gl.mql.list('raw-input');")
                    .threadScope(() -> {
                        executionThread.set(Thread.currentThread());
                        String previous = identity.get();
                        identity.set("scoped");
                        return () -> identity.set(previous);
                    })
                    .conversionVisitor(() -> (value, depth) -> {
                        assertEquals("scoped", identity.get());
                        visits.incrementAndGet();
                    }).build());
            assertEquals("SUCCESS", result.getStatus());
            assertEquals(1, calls.get());
            assertTrue(visits.get() > 1);
            assertNotEquals(Thread.currentThread(), executionThread.get());
            assertNull(identity.get());
            assertEquals("original", pool.submit(identity::get).get());
            int before = visits.get();
            assertEquals("SUCCESS", engine.execute(ScriptExecution.builder().content("return 3;").build()).getStatus());
            assertEquals(before, visits.get());
            engine.close();
            assertFalse(pool.isShutdown());
        } finally {
            engine.close();
            pool.shutdownNow();
        }
    }

    @Test
    void conversionBudgetCanRejectBeforeWalkingHugeOrCyclicResult() {
        DefaultScriptEngine engine = new ScriptEngineBuilder().build();
        try {
            ScriptResult large = engine.execute(ScriptExecution.builder()
                    .content("return new Array(10000000);")
                    .conversionVisitor(() -> (value, depth) -> {
                        if (value != null && value.hasArrayElements() && value.getArraySize() > 4) {
                            throw new IllegalArgumentException("测试容器预算");
                        }
                    }).build());
            assertEquals("ERROR", large.getStatus());
            assertTrue(large.getError().getMessage().contains("测试容器预算"));
            ScriptResult cyclic = engine.execute(ScriptExecution.builder()
                    .content("const x = {}; x.self = x; return x;")
                    .conversionVisitor(() -> (value, depth) -> {
                        if (depth > 3) {
                            throw new IllegalArgumentException("测试深度预算");
                        }
                    }).build());
            assertEquals("ERROR", cyclic.getStatus());
            assertTrue(cyclic.getError().getMessage().contains("测试深度预算"));
            assertEquals("SUCCESS", engine.execute(ScriptExecution.builder().content("return [1,2];").build()).getStatus());
        } finally {
            engine.close();
        }
    }

    @Test
    void queuedCancellationReportsNotStartedExactlyOnce() {
        AtomicInteger notStarted = new AtomicInteger();
        AtomicInteger entered = new AtomicInteger();
        ObservedScriptTask task = new ObservedScriptTask(entered::incrementAndGet, new ScriptExecutionObserver() {
            @Override public void notStarted() { notStarted.incrementAndGet(); }
        });
        task.cancel(true);
        task.cancel(true);
        task.run();
        assertEquals(1, notStarted.get());
        assertEquals(0, entered.get());
    }

    @Test
    void cancellationDoesNotReportExitUntilHostCallActuallyReturns() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch exited = new CountDownLatch(1);
        ObservedScriptTask task = new ObservedScriptTask(() -> {
            entered.countDown();
            boolean interrupted = false;
            while (true) {
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("等待释放超时");
                    }
                    break;
                } catch (InterruptedException ignored) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            return 1;
        }, new ScriptExecutionObserver() {
            @Override public void exited() { exited.countDown(); }
        });
        try {
            pool.execute(task);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(task.cancel(true));
            assertEquals(1, exited.getCount());
            release.countDown();
            assertTrue(exited.await(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void rejectedSubmissionNotifiesAndDoesNotExecuteOnCaller() {
        var pool = Executors.newSingleThreadExecutor();
        pool.shutdown();
        AtomicInteger notStarted = new AtomicInteger();
        AtomicInteger opened = new AtomicInteger();
        DefaultScriptEngine engine = new ScriptEngineBuilder().workerExecutor(pool, false).build();
        try {
            ScriptResult result = engine.execute(ScriptExecution.builder().content("return 42;")
                    .threadScope(() -> { opened.incrementAndGet(); return () -> {}; })
                    .observer(new ScriptExecutionObserver() {
                        @Override public void notStarted() { notStarted.incrementAndGet(); }
                    }).build());
            assertEquals("REJECTED", result.getError().getType());
            assertEquals(1, notStarted.get());
            assertEquals(0, opened.get());
        } finally {
            engine.close();
        }
    }
}
