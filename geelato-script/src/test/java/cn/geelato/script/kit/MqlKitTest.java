package cn.geelato.script.kit;

import cn.geelato.core.orm.Dao;
import cn.geelato.script.core.DefaultScriptEngine;
import cn.geelato.script.core.ScriptEngineBuilder;
import cn.geelato.script.core.ScriptExecution;
import cn.geelato.script.core.ScriptResult;
import cn.geelato.script.kit.builtin.MqlKit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * MqlKit 门禁路径单测（不触平台元数据）：
 * query/save/delete 的真实链路（MqlQueryProcessor + daoSupplier + ormWrapper）留待平台侧集成验证。
 */
class MqlKitTest {

    private static DefaultScriptEngine noDaoEngine;
    private static DefaultScriptEngine gatedEngine;

    @BeforeAll
    static void init() {
        noDaoEngine = new ScriptEngineBuilder().build();
        gatedEngine = new ScriptEngineBuilder()
                .daoSupplier(MqlKitTest::stubDao)
                .daoWriteEnabled(false)
                .build();
    }

    @AfterAll
    static void shutdown() {
        noDaoEngine.close();
        gatedEngine.close();
    }

    private static Dao stubDao() {
        return null;
    }

    @Test
    void listWithoutDaoSupplierThrowsPrecisely() {
        ScriptResult result = noDaoEngine.execute(ScriptExecution.builder()
                .content("return $gl.mql.list('{\"platform_user\": {}}')").build());
        assertEquals("ERROR", result.getStatus());
        assertTrue(result.getError().getMessage().contains("ORM Dao 未配置"), result.getError().getMessage());
    }

    @Test
    void saveRejectedWhenWriteDisabled() {
        ScriptResult result = gatedEngine.execute(ScriptExecution.builder()
                .content("return $gl.mql.save('{\"platform_user\": {\"userName\": \"a\"}}')").build());
        assertEquals("ERROR", result.getStatus());
        assertTrue(result.getError().getMessage().contains("MQL 写通道未启用"), result.getError().getMessage());
    }

    @Test
    void deleteByGqlRejectedWhenWriteDisabled() {
        ScriptResult result = gatedEngine.execute(ScriptExecution.builder()
                .content("return $gl.mql.deleteByGql('{\"platform_user\": {\"id|eq\": \"1\"}}')").build());
        assertEquals("ERROR", result.getStatus());
        assertTrue(result.getError().getMessage().contains("MQL 写通道未启用"), result.getError().getMessage());
    }

    @Test
    void deleteByIdRejectedWhenWriteDisabled() {
        ScriptResult result = gatedEngine.execute(ScriptExecution.builder()
                .content("return $gl.mql.delete('platform_user', 'id1,id2')").build());
        assertEquals("ERROR", result.getStatus());
        assertTrue(result.getError().getMessage().contains("MQL 写通道未启用"), result.getError().getMessage());
    }

    @Test
    void optionalDelegateReceivesAllOperationsAndOriginalDryRunChoice() {
        List<MqlOperationExecutor.Request> calls = new ArrayList<>();
        List<Boolean> dryRuns = new ArrayList<>();
        DefaultScriptEngine engine = new ScriptEngineBuilder().daoSupplier(MqlKitTest::stubDao)
                .daoWriteEnabled(true)
                .registerScoped("mql", MqlKit.class, ctx -> new MqlKit(ctx, (request, context) -> {
                    calls.add(request);
                    dryRuns.add(context.isDaoDryRun());
                    return Map.of("kind", request.operation().name());
                })).build();
        String content = """
                return [
                    $gl.mql.list('raw-list').kind,
                    $gl.mql.multiList('raw-multi-list').kind,
                    $gl.mql.save('raw-save').kind,
                    $gl.mql.batchSave('raw-batch').kind,
                    $gl.mql.multiSave('raw-multi-save').kind,
                    $gl.mql.delete(' entity ', 'id1,id2').kind,
                    $gl.mql.deleteByGql('raw-delete').kind
                ];
                """;
        try {
            ScriptResult first = engine.execute(ScriptExecution.builder().content(content).build());
            assertEquals("SUCCESS", first.getStatus());
            assertEquals(List.of("LIST", "MULTI_LIST", "SAVE", "BATCH_SAVE", "MULTI_SAVE", "DELETE", "DELETE_BY_GQL"), first.getValue());
            assertEquals(7, calls.size());
            assertTrue(dryRuns.stream().allMatch(Boolean::booleanValue));
            assertEquals("raw-batch", calls.get(3).mql());
            assertEquals("entity", calls.get(5).entityName());
            assertEquals("id1,id2", calls.get(5).id());
            calls.clear();
            dryRuns.clear();
            ScriptResult second = engine.execute(ScriptExecution.builder().content(content).dryRun(false).build());
            assertEquals(first.getValue(), second.getValue());
            assertEquals(7, calls.size());
            assertFalse(dryRuns.stream().anyMatch(Boolean::booleanValue));
        } finally {
            engine.close();
        }
    }

    @Test
    void optionalDelegateCannotBypassDaoWriteOrDeleteArgumentGates() {
        AtomicInteger calls = new AtomicInteger();
        MqlOperationExecutor delegate = (request, context) -> { calls.incrementAndGet(); return null; };
        MqlKit noDao = new MqlKit(KitContext.builder().build(), delegate);
        assertThrows(IllegalArgumentException.class, () -> noDao.list("raw"));
        assertThrows(IllegalArgumentException.class, () -> noDao.multiList("raw"));
        MqlKit gated = new MqlKit(KitContext.builder().daoSupplier(MqlKitTest::stubDao).build(), delegate);
        assertThrows(IllegalArgumentException.class, () -> gated.save("raw"));
        assertThrows(IllegalArgumentException.class, () -> gated.batchSave("raw"));
        assertThrows(IllegalArgumentException.class, () -> gated.multiSave("raw"));
        assertThrows(IllegalArgumentException.class, () -> gated.delete("entity", "id"));
        assertThrows(IllegalArgumentException.class, () -> gated.deleteByGql("raw"));
        MqlKit writable = new MqlKit(KitContext.builder().daoSupplier(MqlKitTest::stubDao)
                .daoWriteEnabled(true).build(), delegate);
        assertThrows(IllegalArgumentException.class, () -> writable.delete(" ", "id"));
        assertThrows(IllegalArgumentException.class, () -> writable.delete("entity", " "));
        assertThrows(IllegalArgumentException.class, () -> writable.explain("raw", "unsupported"));
        assertEquals(0, calls.get());
    }

    @Test
    void explainRejectsUnknownOp() {
        ScriptResult result = gatedEngine.execute(ScriptExecution.builder()
                .content("return $gl.mql.explain('{\"platform_user\": {}}', 'truncate')").build());
        assertEquals("ERROR", result.getStatus());
        assertTrue(result.getError().getMessage().contains("不支持的 explain 操作"), result.getError().getMessage());
    }
}
