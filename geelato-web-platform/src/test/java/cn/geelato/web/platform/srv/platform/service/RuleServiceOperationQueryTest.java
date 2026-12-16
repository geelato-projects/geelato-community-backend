package cn.geelato.web.platform.srv.platform.service;

import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.mql.execute.BoundPageSql;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.mql.spi.MqlKeywordExtension;
import cn.geelato.core.orm.Dao;
import cn.geelato.core.orm.event.OrmOperationListener;
import cn.geelato.core.orm.event.QueryEventContext;
import cn.geelato.core.util.BeansUtils;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.Id;
import cn.geelato.web.platform.cache.MetaCacheProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 查询最终逻辑结果的接线测试，缓存为隔离内存 stub，不连接外部服务。 */
public class RuleServiceOperationQueryTest {
    @Entity(name = "scope_query_a", table = "scope_query_a")
    public static class EntityA {
        @Id @Col(name = "id", dataType = "VARCHAR") private String id;
    }
    @Entity(name = "scope_query_b", table = "scope_query_b")
    public static class EntityB {
        @Id @Col(name = "id", dataType = "VARCHAR") private String id;
    }

    private ApplicationContext previous;
    private StaticApplicationContext application;
    private RuleService service;
    private final List<QueryEventContext> results = new ArrayList<>();
    private int commits;
    private int discards;
    private int queries;
    private boolean failObserver;
    private List<Map<String, Object>> rows = List.of(Map.of("id", "one"));

    @BeforeEach
    void setUp() {
        previous = BeansUtils.getApplicationContext();
        MetaManager.singleInstance().parseOne(EntityA.class);
        MetaManager.singleInstance().parseOne(EntityB.class);
        for (String entity : List.of("scope_query_a", "scope_query_b")) {
            MetaManager.singleInstance().getByEntityName(entity).getTableMeta().setCacheType("BackEnd");
        }
        application = new StaticApplicationContext();
        application.getBeanFactory().registerSingleton("keyword", new MqlKeywordExtension() {
            @Override public boolean supports(String keyword) { return "@probe".equals(keyword); }
            @Override public Object parse(String keyword, Object value, String operation, String path) { return "probe"; }
        });
        application.getBeanFactory().registerSingleton("listener", new OrmOperationListener() {
            @Override public boolean supports(Operation operation) { return true; }
            @Override public Observation prepare(Operation operation) {
                return new Observation() {
                    @Override public void queried(QueryEventContext context, Object result) {
                        if (failObserver) throw new IllegalStateException("测试观察器失败");
                        results.add(context);
                    }
                    @Override public void afterCommit() { commits++; }
                    @Override public void discarded() { discards++; }
                };
            }
        });
        new BeansUtils().setApplicationContext(application);
        service = new RuleService();
        service.dao = new Dao(null) {
            @Override public Map<String, Object> queryForMap(BoundSql sql) { queries++; return Map.of("id", "one"); }
            @Override public <T> T queryForObject(BoundSql sql, Class<T> type) { queries++; return type.cast("one"); }
            @Override public <T> List<T> queryForOneColumnList(BoundSql sql, Class<T> type) { queries++; return List.of(type.cast("one")); }
            @Override public List<Map<String, Object>> queryForMapList(BoundPageSql sql) { queries++; return rows; }
            @Override public Long queryTotal(BoundPageSql sql) { throw new AssertionError("不应新增 count SQL"); }
        };
        Map<String, Object> cache = new HashMap<>();
        ReflectionTestUtils.setField(service, "metaCache", new MetaCacheProvider<>() {
            @Override public void putCache(String key, Object value) { cache.put(key, value); }
            @Override public Object getCache(String key) { return cache.get(key); }
            @Override public boolean exists(String key) { return cache.containsKey(key); }
        });
    }

    @AfterEach
    void tearDown() {
        new BeansUtils().setApplicationContext(previous);
        if (application != null) application.close();
    }

    private String query(String entity, boolean extended) {
        return "{" + (extended ? "\"@probe\":\"x\"," : "") + "\"" + entity + "\":{\"@fs\":\"id\"}}";
    }

    @Test
    void allReturnShapesObserveCacheMissAndHitWithoutAdditionalSql() {
        String input = query("scope_query_a", true);
        for (int i = 0; i < 2; i++) {
            assertEquals(Map.of("id", "one"), service.queryForMap(input));
            assertEquals("one", service.queryForObject(input, String.class));
            assertEquals(List.of("one"), service.queryForOneColumnList(input, String.class));
            Map<String, Object> page = service.queryForMapList(input, false);
            assertEquals(rows, page.get("data"));
            assertEquals(1L, page.get("total"));
            assertEquals(i == 1, Boolean.TRUE.equals(page.get("cache")));
        }
        assertEquals(4, queries);
        assertEquals(8, commits);
        assertEquals(8, results.size());
        for (int i = 0; i < results.size(); i++) {
            assertTrue(results.get(i).isLogical());
            assertEquals(i >= 4, results.get(i).isCacheHit());
            assertEquals(1, results.get(i).getRowCount());
        }
    }

    @Test
    void ordinaryCacheEntryIsReusedAndMultiQueryKeepsIndividualHitFlags() {
        service.queryForMapList(query("scope_query_a", false), false);
        assertEquals(0, commits);
        Map<String, Object> page = service.queryForMultiMapList(
                "[" + query("scope_query_a", true) + "," + query("scope_query_b", true) + "]", false);
        assertEquals(List.of(true, false), results.stream().map(QueryEventContext::isCacheHit).toList());
        assertEquals(2, queries);
        assertEquals(1, commits);
        assertFalse(page.containsKey("cache"));
        results.clear();
        assertEquals(true, service.queryForMultiMapList(
                "[" + query("scope_query_a", true) + "," + query("scope_query_b", true) + "]", false).get("cache"));
        assertEquals(List.of(true, true), results.stream().map(QueryEventContext::isCacheHit).toList());
        assertEquals(2, queries);
    }

    @Test
    void emptyResultStillHasLogicalSummaryAndObserverFailureDoesNotChangeResponse() {
        rows = List.of();
        Map<String, Object> plain = service.queryForMapList(query("scope_query_a", false), false);
        Map<String, Object> observed = service.queryForMapList(query("scope_query_a", true), false);
        assertEquals(plain.get("data"), observed.get("data"));
        assertEquals(0L, observed.get("total"));
        assertEquals(0, results.get(0).getRowCount());
        failObserver = true;
        assertEquals(observed, service.queryForMapList(query("scope_query_a", true), false));
        assertEquals(1, queries);
        assertEquals(1, discards);
    }
}
