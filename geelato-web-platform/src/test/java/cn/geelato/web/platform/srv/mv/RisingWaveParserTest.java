package cn.geelato.web.platform.srv.mv;

import cn.geelato.web.platform.srv.mv.engine.MaterializedViewEngine;
import cn.geelato.web.platform.srv.mv.engine.risingwave.RisingWaveParser;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RisingWaveParserTest {

    private static final Collection<String> CDC_TABLES = List.of("gl_1_db_orders");

    private static boolean allPassed(List<MaterializedViewEngine.CheckResult> items) {
        return items.stream().allMatch(MaterializedViewEngine.CheckResult::passed);
    }

    @Test
    void parseCdcTableDdlWithSnapshotClause() {
        String ddl = "CREATE TABLE IF NOT EXISTS \"gl_1_db_orders\" (\"id\" bigint, PRIMARY KEY (\"id\")) "
                + "FROM \"gl_1_src\" TABLE 'shop.orders' WITH ( snapshot = 'true' )";
        RisingWaveParser.CdcTableDdlParsed parsed = RisingWaveParser.parseCdcTableDdl(ddl);
        assertEquals("gl_1_db_orders", parsed.tableName());
        assertEquals("gl_1_src", parsed.sourceName());
        assertEquals("shop", parsed.sourceDatabase());
        assertEquals("orders", parsed.sourceTable());
        assertEquals(List.of("id"), parsed.primaryKeys());
    }

    @Test
    void parseCdcTableDdlWithoutWithClauseStillWorks() {
        String ddl = "CREATE TABLE IF NOT EXISTS \"gl_1_db_orders\" (\"id\" bigint, PRIMARY KEY (\"id\")) "
                + "FROM \"gl_1_src\" TABLE 'shop.orders'";
        RisingWaveParser.CdcTableDdlParsed parsed = RisingWaveParser.parseCdcTableDdl(ddl);
        assertEquals("orders", parsed.sourceTable());
    }

    @Test
    void parseCdcTableDdlRejectsInvalidSnapshotValue() {
        String ddl = "CREATE TABLE IF NOT EXISTS \"gl_1_db_orders\" (\"id\" bigint, PRIMARY KEY (\"id\")) "
                + "WITH ( snapshot = 'yes' ) FROM \"gl_1_src\" TABLE 'shop.orders'";
        assertThrows(RisingWaveParser.DdlParseException.class, () -> RisingWaveParser.parseCdcTableDdl(ddl));
    }

    @Test
    void parseMvDdlWithSourceRateLimit() {
        String ddl = "CREATE MATERIALIZED VIEW \"mv_orders\" WITH ( source_rate_limit = 50000 ) "
                + "AS SELECT id FROM gl_1_db_orders";
        RisingWaveParser.MvDdlParsed parsed = RisingWaveParser.parseMvDdl(ddl);
        assertEquals("mv_orders", parsed.viewName());
        assertEquals("SELECT id FROM gl_1_db_orders", parsed.body());
    }

    @Test
    void parseMvDdlWithoutWithClauseStillWorks() {
        RisingWaveParser.MvDdlParsed parsed = RisingWaveParser.parseMvDdl(
                "CREATE MATERIALIZED VIEW \"mv_orders\" AS SELECT id FROM gl_1_db_orders");
        assertEquals("SELECT id FROM gl_1_db_orders", parsed.body());
    }

    @Test
    void validateSourceAcceptsServerId() {
        String ddl = "CREATE SOURCE IF NOT EXISTS \"gl_1_src\" WITH (\n"
                + "  connector = 'mysql-cdc',\n"
                + "  hostname = '10.0.0.1',\n"
                + "  port = '3306',\n"
                + "  username = 'rw',\n"
                + "  password = '******',\n"
                + "  database.name = 'shop',\n"
                + "  server.id = '101000'\n"
                + ")";
        List<MaterializedViewEngine.CheckResult> items = RisingWaveParser.validateSource(ddl, "gl_1_src", "shop");
        assertTrue(allPassed(items));
        assertTrue(items.stream().anyMatch(i -> "source-server-id".equals(i.item()) && i.passed()));
    }

    @Test
    void validateSourceRejectsNonNumericServerId() {
        String ddl = "CREATE SOURCE IF NOT EXISTS \"gl_1_src\" WITH (\n"
                + "  connector = 'mysql-cdc',\n"
                + "  hostname = '10.0.0.1',\n"
                + "  port = '3306',\n"
                + "  username = 'rw',\n"
                + "  password = '******',\n"
                + "  database.name = 'shop',\n"
                + "  server.id = 'abc'\n"
                + ")";
        List<MaterializedViewEngine.CheckResult> items = RisingWaveParser.validateSource(ddl, "gl_1_src", "shop");
        assertTrue(items.stream().anyMatch(i -> "source-server-id".equals(i.item()) && !i.passed()));
    }

    @Test
    void validateMvAcceptsWithClauseDdl() {
        String ddl = "CREATE MATERIALIZED VIEW \"mv_orders\" WITH ( source_rate_limit = 50000 ) "
                + "AS SELECT id FROM gl_1_db_orders";
        List<MaterializedViewEngine.CheckResult> items = RisingWaveParser.validateMv(ddl, "mv_orders", CDC_TABLES);
        assertTrue(allPassed(items));
    }

    @Test
    void validateCdcTableAcceptsSnapshotClauseDdl() {
        String ddl = "CREATE TABLE IF NOT EXISTS \"gl_1_db_orders\" (\"id\" bigint, PRIMARY KEY (\"id\")) "
                + "WITH ( snapshot = 'false' ) FROM \"gl_1_src\" TABLE 'shop.orders'";
        List<MaterializedViewEngine.CheckResult> items = RisingWaveParser.validateCdcTable(
                ddl, "gl_1_db_orders", "gl_1_src", "shop", "orders", List.of("id"));
        assertTrue(allPassed(items));
    }
}
