package cn.geelato.web.platform.srv.platform.service;

import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.orm.Dao;
import cn.geelato.core.orm.event.OrmEventOperations;
import cn.geelato.core.orm.event.SaveEventContext;
import cn.geelato.core.orm.event.DeleteEventContext;
import cn.geelato.lang.meta.DeleteMode;
import cn.geelato.core.orm.event.OrmOperationListener;
import cn.geelato.core.mql.spi.MqlKeywordExtension;
import cn.geelato.core.util.BeansUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.StaticApplicationContext;
import java.util.ArrayList;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.Id;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import cn.geelato.core.orm.SqlDuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 保留既有事务选择，约束整批回滚与无事务部分成功的行为边界。 */
public class RuleServiceTransactionTest {
    @Entity(name = "rule_scope_test", table = "rule_scope_test")
    public static class TestEntity {
        @Id @Col(name = "id", dataType = "VARCHAR")
        private String id;
        @Col(name = "name", dataType = "VARCHAR")
        private String name;
        @Col(name = "del_status", dataType = "INTEGER")
        private Integer delStatus;
    }

    @Entity(name = "rule_scope_alias", table = "rule_scope_test")
    public static class AliasEntity {
        @Id @Col(name = "id", dataType = "VARCHAR") private String id;
        @Col(name = "name", dataType = "VARCHAR") private String name;
    }

    private JdbcTemplate jdbc;
    private RuleService service;
    private TransactionTemplate transaction;
    private ApplicationContext previousContext;
    private StaticApplicationContext application;
    private final List<Integer> committedSizes = new ArrayList<>();
    private final List<DeleteEventContext> deleted = new ArrayList<>();
    private int prepared;
    private int discarded;

    @BeforeEach
    void setUp() {
        previousContext = BeansUtils.getApplicationContext();
        application = new StaticApplicationContext();
        application.getBeanFactory().registerSingleton("keyword", new MqlKeywordExtension() {
            @Override public boolean supports(String keyword) { return "@probe".equals(keyword); }
            @Override public Object parse(String keyword, Object value, String operation, String path) { return "probe"; }
        });
        application.getBeanFactory().registerSingleton("observer", new OrmOperationListener() {
            @Override public boolean supports(Operation operation) { return true; }
            @Override public Observation prepare(Operation operation) {
                prepared++;
                return new Observation() {
                    int saved;
                    @Override public void saved(SaveEventContext context) { saved++; }
                    @Override public void deleted(DeleteEventContext context) { deleted.add(context); }
                    @Override public void afterCommit() { committedSizes.add(saved); }
                    @Override public void discarded() { discarded++; }
                };
            }
        });
        new BeansUtils().setApplicationContext(application);
        MetaManager.singleInstance().parseOne(TestEntity.class);
        MetaManager.singleInstance().parseOne(AliasEntity.class);
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:rule_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("create table rule_scope_test (id varchar(80) primary key, name varchar(80), del_status integer default 0)");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        service = new RuleService();
        service.dao = new Dao(jdbc) {
            @Override
            public String save(BoundSql sql) {
                SaveCommand command = (SaveCommand) sql.getCommand();
                String name = (String) command.getValueMap().get("name");
                if ("fail".equals(name)) {
                    return "saveFail";
                }
                if ("throw".equals(name)) {
                    throw new IllegalArgumentException("模拟子记录失败");
                }
                OrmEventOperations.save(new SaveEventContext(this, null, null, sql, command),
                        () -> jdbc.update("insert into rule_scope_test(id,name) values (?,?)", command.getPK(), name));
                return command.getPK();
            }
        };
    }

    @AfterEach
    void tearDown() {
        new BeansUtils().setApplicationContext(previousContext);
        if (application != null) application.close();
        if (jdbc != null) {
            jdbc.execute("SET DB_CLOSE_DELAY 0");
        }
    }

    private int rows() {
        return jdbc.queryForObject("select count(*) from rule_scope_test", Integer.class);
    }

    @Test
    void transactionalBatchWithFailureDoesNotCommitAfterRollback() {
        Object result = assertDoesNotThrow(() -> service.batchSave("""
                {"rule_scope_test":[{"name":"ok"},{"name":"fail"}]}
                """, true));
        assertEquals(List.of(), result);
        assertEquals(0, rows());
    }

    @Test
    void childFailureRollsBackTheWholeTransactionalBatch() {
        Object result = assertDoesNotThrow(() -> service.batchSave("""
                {"rule_scope_test":[{"name":"parent","#rule_scope_test":{"name":"fail"}}]}
                """, true));
        assertEquals(List.of(), result);
        assertEquals(0, rows());
    }

    @Test
    void exceptionInChildIsPreservedAndRollsBack() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> service.batchSave("""
                {"rule_scope_test":[{"name":"parent","#rule_scope_test":{"name":"throw"}}]}
                """, true));
        assertEquals("模拟子记录失败", error.getMessage());
        assertEquals(0, rows());
    }

    @Test
    void nonTransactionalBatchPreservesSuccessfulSubset() {
        Object result = service.batchSave("""
                {"rule_scope_test":[{"name":"ok1"},{"name":"fail"},{"name":"ok2"}]}
                """, false);
        assertEquals(2, ((List<?>) result).size());
        assertEquals(2, rows());
    }

    @Test
    void observerWaitsForOuterCommitAndIncludesWholeTree() {
        transaction.executeWithoutResult(status -> {
            service.batchSave("""
                    {"@probe":"x","rule_scope_test":[
                    {"name":"parent","#rule_scope_test":{"name":"child"}},{"name":"second"}]}
                    """, true);
            assertTrue(committedSizes.isEmpty());
            assertEquals(3, rows());
        });
        assertEquals(List.of(3), committedSizes);
        assertEquals(1, prepared);
    }

    @Test
    void observerDiscardsOnBatchAndOuterRollback() {
        service.batchSave("""
                {"@probe":"x","rule_scope_test":[{"name":"ok"},{"name":"fail"}]}
                """, true);
        transaction.executeWithoutResult(status -> {
            service.batchSave("""
                    {"@probe":"x","rule_scope_test":[{"name":"ok"}]}
                    """, true);
            status.setRollbackOnly();
        });
        assertEquals(0, rows());
        assertTrue(committedSizes.isEmpty());
        assertEquals(2, discarded);
    }

    @Test
    void nonTransactionalObserverOnlySeesSuccessfulRows() {
        service.batchSave("""
                {"@probe":"x","rule_scope_test":[{"name":"ok1"},{"name":"fail"},{"name":"ok2"}]}
                """, false);
        assertEquals(List.of(2), committedSizes);
        assertEquals(2, rows());
    }

    @Test
    void nonTransactionalTreeFailureDiscardsWithoutPretendingWritesWereRolledBack() {
        assertEquals("saveFail", service.save(null, """
                {"@probe":"x","rule_scope_test":{"name":"parent","#rule_scope_test":{"name":"fail"}}}
                """));
        assertEquals(1, rows());
        assertTrue(committedSizes.isEmpty());
        assertEquals(1, discarded);
    }

    @Test
    void ordinarySaveDoesNotPrepareAnObserverOrAddATransaction() {
        service.save(null, "{\"rule_scope_test\":{\"name\":\"ok\"}}");
        assertEquals(1, rows());
        assertEquals(0, prepared);
    }

    private String multiInput() {
        return """
                {"@probe":"x","rule_scope_test":{"name":"a"},"rule_scope_alias":{"name":"b"}}
                """;
    }

    @Test
    void multiSaveUsesRealDaoAndWaitsForOuterCommit() {
        service.dao = new Dao(jdbc);
        transaction.executeWithoutResult(status -> {
            assertEquals(2, ((List<?>) service.multiSave(multiInput())).size());
            assertEquals(2, rows());
            assertTrue(committedSizes.isEmpty());
        });
        assertEquals(List.of(2), committedSizes);
    }

    @Test
    void multiSaveOuterRollbackDiscardsAllObservations() {
        service.dao = new Dao(jdbc);
        transaction.executeWithoutResult(status -> {
            service.multiSave(multiInput());
            status.setRollbackOnly();
        });
        assertEquals(0, rows());
        assertTrue(committedSizes.isEmpty());
        assertEquals(1, discarded);
    }

    @Test
    void multiSaveSqlFailureRollsBackItsOwnTransaction() {
        service.dao = new Dao(jdbc);
        SqlDuplicateKeyException error = assertThrows(SqlDuplicateKeyException.class, () -> service.multiSave("""
                {"@probe":"x","rule_scope_test":{"forceId":"same","name":"a"},
                "rule_scope_alias":{"forceId":"same","name":"b"}}
                """));
        assertEquals("23505", error.getSqlState());
        assertEquals(0, rows());
        assertTrue(committedSizes.isEmpty());
        assertEquals(1, discarded);
    }

    @Test
    void deleteReportsRealModeAndZeroAffectedRowsWithoutChangingReturnValue() {
        service.dao = new Dao(jdbc);
        jdbc.update("insert into rule_scope_test(id,name) values ('one','a')");
        transaction.executeWithoutResult(status -> {
            assertEquals(1, service.deleteByGql(null,
                    "{\"@probe\":\"x\",\"rule_scope_test\":{\"id\":\"one\"}}"));
            assertTrue(committedSizes.isEmpty());
        });
        assertEquals(1, rows());
        assertEquals(1, jdbc.queryForObject("select del_status from rule_scope_test where id='one'", Integer.class));
        assertEquals(DeleteMode.LOGIC, deleted.get(0).getCommand().getDeleteMode());
        assertEquals(1, deleted.get(0).getAffectedRows());
        assertEquals(0, service.deleteByGql(null,
                "{\"@probe\":\"x\",\"rule_scope_test\":{\"@physicalDelete\":true,\"id\":\"absent\"}}"));
        assertEquals(DeleteMode.PHYSICAL, deleted.get(1).getCommand().getDeleteMode());
        assertEquals(0, deleted.get(1).getAffectedRows());
        assertEquals(List.of(0, 0), committedSizes);
    }

    @Test
    void physicalDeleteOuterRollbackKeepsRecordAndDiscardsObservation() {
        service.dao = new Dao(jdbc);
        jdbc.update("insert into rule_scope_test(id,name) values ('one','a')");
        transaction.executeWithoutResult(status -> {
            assertEquals(1, service.deleteByGql(null,
                    "{\"@probe\":\"x\",\"rule_scope_test\":{\"@physicalDelete\":true,\"id\":\"one\"}}"));
            status.setRollbackOnly();
        });
        assertEquals(1, rows());
        assertTrue(committedSizes.isEmpty());
        assertEquals(1, discarded);
    }

    @Test
    void successfulBatchStillParticipatesInAnOuterTransaction() {
        transaction.executeWithoutResult(status -> {
            Object result = service.batchSave("{\"rule_scope_test\":[{\"name\":\"ok\"}]}", true);
            assertEquals(1, ((List<?>) result).size());
            status.setRollbackOnly();
        });
        assertEquals(0, rows());
    }
}
