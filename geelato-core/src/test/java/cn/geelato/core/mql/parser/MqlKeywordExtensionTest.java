package cn.geelato.core.mql.parser;

import cn.geelato.core.SessionCtx;
import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.mql.command.CommandBatch;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.mql.spi.MqlKeywordExtension;
import cn.geelato.core.test.support.TestSaveEntity;
import cn.geelato.core.util.BeansUtils;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 只用语法 stub 验证通用扩展；社区测试不包含事件解析器或调度实现。 */
class MqlKeywordExtensionTest {
    private StaticApplicationContext application;
    private final List<ParsedValue> observed = new ArrayList<>();

    private record ParsedValue(String json, String type, String operation, String path) {}

    @BeforeEach
    void setUp() {
        MetaManager.singleInstance().parseOne(TestSaveEntity.class);
        new BeansUtils().setApplicationContext(null);
    }

    @AfterEach
    void tearDown() {
        new BeansUtils().setApplicationContext(null);
        if (application != null) {
            application.close();
        }
    }

    private MqlKeywordExtension stub() {
        return new MqlKeywordExtension() {
            @Override
            public boolean supports(String keyword) {
                return "@probe".equals(keyword);
            }

            @Override
            public Object parse(String keyword, Object value, String operation, String path) {
                ParsedValue parsed = new ParsedValue(JSON.toJSONString(value),
                        value == null ? "null" : value.getClass().getSimpleName(), operation, path);
                observed.add(parsed);
                return parsed;
            }
        };
    }

    private void install(MqlKeywordExtension... providers) {
        application = new StaticApplicationContext();
        for (int i = 0; i < providers.length; i++) {
            application.getBeanFactory().registerSingleton("keyword" + i, providers[i]);
        }
        new BeansUtils().setApplicationContext(application);
    }

    @Test
    void rawObjectsAndArraysNeverBecomeFieldsOrChangeQuerySignature() {
        install(stub());
        JsonTextQueryParser parser = new JsonTextQueryParser();
        QueryCommand plain = parser.parse("{\"TestSaveEntity\":{\"name\":\"Alice\",\"@fs\":\"id,name\"}}");
        QueryCommand extended = parser.parse("""
                {"@probe":{"code":"root"},"TestSaveEntity":{
                  "@probe":[{"code":"node"}],"name":"Alice","@fs":"id,name"}}
                """);
        assertEquals(plain.signatureString(), extended.signatureString());
        assertEquals(plain.getWhere().signatureString(), extended.getWhere().signatureString());
        assertArrayEquals(plain.getFields(), extended.getFields());
        assertEquals(JSONObject.class.getSimpleName(), observed.get(0).type());
        assertEquals(JSONArray.class.getSimpleName(), observed.get(1).type());
        assertEquals("/@probe", extended.getOperationExtensions().get(0).sourcePath());
        assertEquals("/TestSaveEntity/@probe", extended.getCommandExtensions().get(0).sourcePath());
        String serialized = JSON.toJSONString(extended);
        assertFalse(serialized.contains("operationExtensions"));
        assertFalse(serialized.contains("commandExtensions"));
        assertFalse(serialized.contains("@probe"));
    }

    @Test
    void ordinaryCommandsNeedNoProviderAndKeepTheExistingListShape() {
        List<SaveCommand> batch = new JsonTextSaveParser().parseBatch(
                "{\"@biz\":\"legacy\",\"TestSaveEntity\":[{\"name\":\"Alice\"}]}", new SessionCtx());
        assertEquals(ArrayList.class, batch.getClass());
        assertTrue(batch.get(0).getOperationExtensions().isEmpty());
        assertTrue(batch.get(0).getCommandExtensions().isEmpty());
        assertEquals("Alice", batch.get(0).getValueMap().get("name"));
        assertNotNull(new JsonTextDeleteParser().parse(
                "{\"TestSaveEntity\":{\"id\":\"1\",\"@physicalDelete\":true}}", new SessionCtx()));
    }

    @Test
    void uninstalledReservedKeywordFailsBeforeEntityLookupInEveryOperation() {
        assertMissing(() -> new JsonTextQueryParser().parse("{\"@probe\":\"x\",\"absent\":{}}"));
        assertMissing(() -> new JsonTextSaveParser().parse("{\"@probe\":\"x\",\"absent\":{}}", new SessionCtx()));
        assertMissing(() -> new JsonTextSaveParser().parseBatch("{\"@probe\":\"x\",\"absent\":[]}", new SessionCtx()));
        assertMissing(() -> new JsonTextSaveParser().parseMulti("{\"@probe\":\"x\",\"absent\":{}}", new SessionCtx()));
        assertMissing(() -> new JsonTextDeleteParser().parse("{\"@probe\":\"x\",\"absent\":{}}", new SessionCtx()));
        assertMissing(() -> new JsonTextQueryParser().parse("{\"TestSaveEntity\":{\"@probe\":null}}"));
    }

    private void assertMissing(org.junit.jupiter.api.function.Executable action) {
        assertEquals("未安装保留关键词扩展：@probe", assertThrows(IllegalArgumentException.class, action).getMessage());
    }

    @Test
    void batchKeepsOneRootDeclarationAndDistinctRowLocations() {
        install(stub());
        List<SaveCommand> rows = new JsonTextSaveParser().parseBatch("""
                {"@probe":"whole","TestSaveEntity":[
                 {"name":"A","@probe":"row"},{"name":"B","@probe":"row"}]}
                """, new SessionCtx());
        CommandBatch<?> batch = assertInstanceOf(CommandBatch.class, rows);
        assertEquals(1, batch.operationExtensions().size());
        assertEquals(3, observed.size());
        assertTrue(rows.stream().allMatch(row -> row.getOperationExtensions().isEmpty()));
        assertEquals("/TestSaveEntity/0/@probe", rows.get(0).getCommandExtensions().get(0).sourcePath());
        assertEquals("/TestSaveEntity/1/@probe", rows.get(1).getCommandExtensions().get(0).sourcePath());
        assertFalse(rows.get(0).getValueMap().containsKey("@probe"));
        assertThrows(UnsupportedOperationException.class, () -> batch.operationExtensions().clear());
    }

    @Test
    void emptyBatchRetainsOperationMetadataWithoutInventingARow() {
        install(stub());
        var rows = new JsonTextSaveParser().parseBatch(
                "{\"@probe\":\"whole\",\"TestSaveEntity\":[]}", new SessionCtx());
        assertTrue(rows.isEmpty());
        assertEquals(1, ((CommandBatch<?>) rows).operationExtensions().size());
    }

    @Test
    void nestedSaveDeclarationsPreserveParentsAndStablePositions() {
        install(stub());
        SaveCommand root = new JsonTextSaveParser().parse("""
                {"TestSaveEntity":{"name":"parent","@probe":"parent",
                  "#TestSaveEntity":[{"name":"child","@probe":"child"}]}}
                """, new SessionCtx());
        SaveCommand child = root.getCommands().get(0);
        assertSame(root, child.getParentCommand());
        assertEquals("/TestSaveEntity/#TestSaveEntity/0/@probe", child.getCommandExtensions().get(0).sourcePath());
        SaveCommand plain = new JsonTextSaveParser().parse(
                "{\"TestSaveEntity\":{\"name\":\"child\"}}", new SessionCtx());
        assertEquals(new java.util.HashSet<>(List.of(plain.getFields())),
                new java.util.HashSet<>(List.of(child.getFields())));
        assertFalse(child.getValueMap().containsKey("@probe"));
    }

    @Test
    void multiSaveAndMultiQueryKeepTheirExistingInputFormats() {
        install(stub());
        JSONObject input = new JSONObject();
        input.put("@probe", "whole");
        input.put("TestSaveEntity", "{\"name\":\"A\",\"@probe\":\"node\"}");
        var saved = new JsonTextSaveParser().parseMulti(input.toJSONString(), new SessionCtx());
        assertEquals(1, ((CommandBatch<?>) saved).operationExtensions().size());
        assertEquals(1, saved.get(0).getCommandExtensions().size());
        var queries = new JsonTextQueryParser().parseMulti("""
                [{"@probe":"a","TestSaveEntity":{"name":"A"}},
                 {"TestSaveEntity":{"@probe":"b","name":"B"}}]
                """);
        assertEquals("/0/@probe", queries.get(0).getOperationExtensions().get(0).sourcePath());
        assertEquals("/1/TestSaveEntity/@probe", queries.get(1).getCommandExtensions().get(0).sourcePath());
    }

    @Test
    void deleteExtensionsDoNotEnterWhereAndBuiltinModeStillWorks() {
        install(stub());
        JsonTextDeleteParser parser = new JsonTextDeleteParser();
        var plain = parser.parse("{\"TestSaveEntity\":{\"id\":\"1\",\"@physicalDelete\":true}}", new SessionCtx());
        var extended = parser.parse("""
                {"@probe":"root","TestSaveEntity":{"id":"1","@physicalDelete":true,"@probe":["node"]}}
                """, new SessionCtx());
        assertEquals(plain.getDeleteMode(), extended.getDeleteMode());
        assertEquals(plain.getWhere().signatureString(), extended.getWhere().signatureString());
        assertEquals(1, extended.getCommandExtensions().size());
    }

    @Test
    void duplicateProvidersCannotSilentlyOverrideEachOther() {
        install(stub(), stub());
        assertThrows(IllegalStateException.class, () -> new JsonTextQueryParser().parse(
                "{\"@probe\":\"x\",\"TestSaveEntity\":{}}"));
        assertTrue(observed.isEmpty());
    }
}
