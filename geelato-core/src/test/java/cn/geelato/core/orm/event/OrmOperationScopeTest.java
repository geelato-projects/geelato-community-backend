package cn.geelato.core.orm.event;

import cn.geelato.core.mql.command.MqlCommandExtension;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.util.BeansUtils;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 使用隔离 H2 和真实 Spring JDBC 事务验证，不手工调用 afterCommit 冒充提交。 */
class OrmOperationScopeTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private StaticApplicationContext application;
    private org.springframework.context.ApplicationContext previousContext;
    private final List<String> calls = new ArrayList<>();

    @BeforeEach
    void setUp() {
        previousContext = BeansUtils.getApplicationContext();
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:scope_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("create table scope_test (id varchar(50) primary key)");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        application = new StaticApplicationContext();
        application.getBeanFactory().registerSingleton("operationObserver", new OrmOperationListener() {
            @Override
            public boolean supports(Operation operation) { return true; }

            @Override
            public Observation prepare(Operation operation) {
                calls.add("prepare:" + operation.kind());
                return new Observation() {
                    @Override
                    public void saved(SaveEventContext context) {
                        assertTrue(context.isSuccess());
                        calls.add("save:" + context.getCommand().getPK());
                    }

                    @Override
                    public void queried(QueryEventContext context, Object result) {
                        calls.add("query:" + context.isLogical() + ":" + context.isCacheHit());
                    }

                    @Override
                    public void afterCommit() { calls.add("commit:" + operation.kind()); }

                    @Override
                    public void discarded() { calls.add("discard:" + operation.kind()); }
                };
            }
        });
        new BeansUtils().setApplicationContext(application);
    }

    @AfterEach
    void tearDown() {
        new BeansUtils().setApplicationContext(previousContext);
        application.close();
        jdbc.execute("SET DB_CLOSE_DELAY 0");
    }

    private SaveCommand command(String id) {
        SaveCommand command = new SaveCommand();
        command.setPK(id);
        command.setValueMap(Map.of("id", id));
        command.setCommandExtensions(List.of(new MqlCommandExtension("@probe", "/@probe", "stub")));
        return command;
    }

    private void save(SaveCommand command) {
        OrmEventOperations.save(new SaveEventContext(null, null, null, null, command),
                () -> jdbc.update("insert into scope_test(id) values (?)", command.getPK()));
    }

    @Test
    void noTransactionWaitsUntilTheWholeScopeClosesSuccessfully() {
        SaveCommand first = command("a");
        SaveCommand second = command("b");
        try (var scope = OrmOperationScope.open("save", List.of(first, second), false)) {
            save(first);
            save(second);
            assertEquals(List.of("prepare:save", "save:a", "save:b"), calls);
            assertEquals("original", scope.success("original"));
            assertEquals(3, calls.size());
        }
        assertEquals("commit:save", calls.get(3));
        assertEquals(2, jdbc.queryForObject("select count(*) from scope_test", Integer.class));
    }

    @Test
    void scopeClosingBeforeOuterTransactionDoesNotDispatchEarly() {
        SaveCommand command = command("a");
        transaction.executeWithoutResult(status -> {
            try (var scope = OrmOperationScope.open("save", command)) {
                transaction.executeWithoutResult(inner -> save(command));
                scope.success(null);
            }
            assertEquals(List.of("prepare:save", "save:a"), calls);
        });
        assertEquals(List.of("prepare:save", "save:a", "commit:save"), calls);
    }

    @Test
    void innerCommitBeforeScopeCompletionStillWaitsForTheWholeOperation() {
        SaveCommand command = command("a");
        try (var scope = OrmOperationScope.open("save", command)) {
            transaction.executeWithoutResult(status -> save(command));
            assertEquals(List.of("prepare:save", "save:a"), calls);
            scope.success(null);
        }
        assertEquals("commit:save", calls.get(2));
    }

    @Test
    void realRollbackProducesNoCommitEvenAfterScopeReportedSuccess() {
        SaveCommand command = command("a");
        transaction.executeWithoutResult(status -> {
            try (var scope = OrmOperationScope.open("save", command)) {
                save(command);
                scope.success(null);
            }
            status.setRollbackOnly();
        });
        assertEquals(List.of("prepare:save", "save:a", "discard:save"), calls);
        assertEquals(0, jdbc.queryForObject("select count(*) from scope_test", Integer.class));
    }

    @Test
    void failedChildWithoutTransactionDiscardsEventsButDoesNotInventARollback() {
        SaveCommand parent = command("a");
        SaveCommand child = command("a");
        parent.getCommands().add(child);
        assertThrows(RuntimeException.class, () -> {
            try (var scope = OrmOperationScope.open("save", parent)) {
                save(parent);
                save(child);
                scope.success(null);
            }
        });
        assertEquals(List.of("prepare:save", "save:a", "discard:save"), calls);
        assertEquals(1, jdbc.queryForObject("select count(*) from scope_test", Integer.class));
    }

    @Test
    void nestedScopesRestoreTheirParentAndDoNotCaptureUnrelatedCommands() {
        SaveCommand outer = command("outer");
        SaveCommand inner = command("inner");
        try (var a = OrmOperationScope.open("outer", outer)) {
            try (var b = OrmOperationScope.open("inner", inner)) {
                save(inner);
                b.success(null);
            }
            save(command("unrelated"));
            save(outer);
            a.success(null);
        }
        assertEquals(List.of("prepare:outer", "prepare:inner", "save:inner", "commit:inner", "save:outer", "commit:outer"), calls);
    }

    @Test
    void dryRunAndOrdinaryMqlHaveNoOperationObservers() {
        SaveCommand plain = new SaveCommand();
        try (var scope = OrmOperationScope.open("save", plain)) {
            assertFalse(scope.isActive());
            scope.success(null);
        }
        try (var scope = OrmOperationScope.open("save", List.of(command("a")), true)) {
            assertFalse(scope.isActive());
            scope.success(null);
        }
        assertTrue(calls.isEmpty());
    }

    @Test
    void cachedQueryWaitsForRealOuterCommit() {
        transaction.executeWithoutResult(status -> {
            queryScope();
            assertEquals(List.of("prepare:query", "query:true:true"), calls);
        });
        assertEquals(List.of("prepare:query", "query:true:true", "commit:query"), calls);
    }

    @Test
    void cachedQueryIsDiscardedWhenOuterTransactionRollsBack() {
        transaction.executeWithoutResult(status -> {
            queryScope();
            status.setRollbackOnly();
        });
        assertEquals(List.of("prepare:query", "query:true:true", "discard:query"), calls);
    }

    @Test
    void emptyOperationAlsoWaitsForOuterTransaction() {
        transaction.executeWithoutResult(status -> {
            try (var scope = OrmOperationScope.open("empty", command("not-written"))) {
                scope.success(List.of());
            }
            assertEquals(List.of("prepare:empty"), calls);
            status.setRollbackOnly();
        });
        assertEquals(List.of("prepare:empty", "discard:empty"), calls);
    }

    private void queryScope() {
        QueryCommand query = new QueryCommand();
        query.setCommandExtensions(List.of(new MqlCommandExtension("@probe", "/@probe", "stub")));
        try (var scope = OrmOperationScope.open("query", query)) {
            scope.success(scope.queryResult(null, query, null, List.of(), true, 0L, 0));
        }
    }

    @Test
    void logicalCacheHitRequiresNoSqlAndRetainsTheOriginalResult() {
        QueryCommand query = new QueryCommand();
        query.setCommandExtensions(List.of(new MqlCommandExtension("@probe", "/@probe", "stub")));
        List<Map<String, Object>> cached = List.of(Map.of("id", "a"));
        try (var scope = OrmOperationScope.open("query", query)) {
            assertSame(cached, scope.queryResult(null, query, null, cached, true, 1L, 1));
            scope.success(cached);
        }
        assertEquals(List.of("prepare:query", "query:true:true", "commit:query"), calls);
    }
}
