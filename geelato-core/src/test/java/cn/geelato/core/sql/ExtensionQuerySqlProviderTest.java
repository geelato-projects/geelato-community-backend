package cn.geelato.core.sql;

import cn.geelato.core.ds.DataSourceManager;
import cn.geelato.core.ds.spi.DataSourceDefinitionLoader;
import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.IdEntity;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.execute.BoundPageSql;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.mql.parser.JsonTextQueryParser;
import cn.geelato.core.orm.Dao;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.ExtensionOf;
import cn.geelato.lang.meta.ForeignKey;
import lombok.Getter;
import lombok.Setter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @ExtensionOf 读联动 SQL 生成：双扩展（共享主键 + 外键列模式）JOIN、`*` 展开排除关联列、
 * 扩展字段 WHERE/ORDER、外键 JOIN 与扩展 JOIN 共存、count 同构。
 */
class ExtensionQuerySqlProviderTest {

    private static final MetaManager metaManager = MetaManager.singleInstance();
    private static final SqlManager sqlManager = SqlManager.singleInstance();

    @BeforeAll
    static void setUp() {
        DataSourceManager.singleInstance().setDefinitionLoader(new DataSourceDefinitionLoader() {
            @Override
            public List<Map<String, Object>> load(Dao dao) {
                return List.of();
            }

            @Override
            public Map<String, Object> loadOne(String key) {
                return null;
            }
        });
        metaManager.parseOne(ExtQryDeptEntity.class);
        metaManager.parseOne(ExtQryMainEntity.class);
        metaManager.parseOne(ExtQryExtAEntity.class);
        metaManager.parseOne(ExtQryExtBEntity.class);
        metaManager.parseOne(ExtQryMain2Entity.class);
        metaManager.parseOne(ExtQryExtCEntity.class);
    }

    @AfterAll
    static void tearDown() {
        metaManager.removeOne("ExtQryDept");
        metaManager.removeOne("ExtQryMain");
        metaManager.removeOne("ExtQryExtA");
        metaManager.removeOne("ExtQryExtB");
        metaManager.removeOne("ExtQryMain2");
        metaManager.removeOne("ExtQryExtC");
    }

    /**
     * 主实体 ExtQryMain 持有：@ForeignKey 指向第三表 ExtQryDept（外键 JOIN 共存）
     * + 扩展一 ExtQryExtA（共享主键）+ 扩展二 ExtQryExtB（外键列 order_id）。
     * 主表别名 tA、外键表 tB、扩展一 tC、扩展二 tD（分配顺序：主表→预热扩展→外键）。
     */
    private static final String FROM_SEGMENT =
            "from t_ext_qry_main t\\d+ "
                    + "left join t_ext_qry_ext_a t\\d+ on t\\d+\\.id=t\\d+\\.id "
                    + "left join t_ext_qry_ext_b t\\d+ on t\\d+\\.id=t\\d+\\.order_id";

    @Test
    void defaultFieldsExpandedWithExtensionColumns() {
        QueryCommand cmd = new JsonTextQueryParser().parse("{\"ExtQryMain\":{\"title|eq\":\"x\"}}");
        BoundSql bs = sqlManager.generateQuerySql(cmd);
        String sql = strip(bs.getSql());
        // t0.* + 扩展一(remark,priority；id 关联列排除) + 扩展二(invoice_title/paid_amount；order_id 与主键排除)
        assertTrue(sql.matches("select t\\d+\\.\\*,t\\d+\\.remark,t\\d+\\.priority,"
                + "t\\d+\\.invoice_title invoiceTitle,t\\d+\\.paid_amount paidAmount "
                + FROM_SEGMENT + " where t\\d+\\.title=\\?"), sql);
    }

    @Test
    void explicitStarExpanded() {
        QueryCommand cmd = new JsonTextQueryParser().parse("{\"ExtQryMain\":{\"@fs\":\"*\",\"title|eq\":\"x\"}}");
        BoundSql bs = sqlManager.generateQuerySql(cmd);
        String sql = strip(bs.getSql());
        assertTrue(sql.matches("select t\\d+\\.\\*,t\\d+\\.remark,t\\d+\\.priority,"
                + "t\\d+\\.invoice_title invoiceTitle,t\\d+\\.paid_amount paidAmount "
                + FROM_SEGMENT + " where t\\d+\\.title=\\?"), sql);
    }

    @Test
    void explicitMixedFieldsOutputExtensionColumns() {
        QueryCommand cmd = new JsonTextQueryParser().parse(
                "{\"ExtQryMain\":{\"@fs\":\"title,remark,invoiceTitle\",\"title|eq\":\"x\"}}");
        BoundSql bs = sqlManager.generateQuerySql(cmd);
        String sql = strip(bs.getSql());
        assertTrue(sql.matches("select t\\d+\\.title,t\\d+\\.remark,t\\d+\\.invoice_title invoiceTitle "
                + FROM_SEGMENT + " where t\\d+\\.title=\\?"), sql);
    }

    @Test
    void extensionFieldWhereAndOrder() {
        QueryCommand cmd = new JsonTextQueryParser().parse(
                "{\"ExtQryMain\":{\"priority|gte\":\"2\",\"paidAmount|gt\":\"0\",\"@order\":\"priority|-,paidAmount|+\"}}");
        BoundSql bs = sqlManager.generateQuerySql(cmd);
        String sql = strip(bs.getSql());
        assertTrue(sql.matches("select t\\d+\\.\\*,t\\d+\\.remark,t\\d+\\.priority,"
                + "t\\d+\\.invoice_title invoiceTitle,t\\d+\\.paid_amount paidAmount "
                + FROM_SEGMENT
                + " where t\\d+\\.priority>=\\? and t\\d+\\.paid_amount>\\?"
                + " order by t\\d+\\.priority desc,t\\d+\\.paid_amount asc"), sql);
        assertEquals(2, bs.getParams().length);
        assertEquals("2", bs.getParams()[0].toString());
        assertEquals("0", bs.getParams()[1].toString());
    }

    @Test
    void auditFieldsGovernedByMainExcludedFromOutput() {
        // 扩展实体带与主实体重名的审计字段（createAt/creator/delStatus）——归主实体管辖：不作为扩展输出列
        QueryCommand cmd = new JsonTextQueryParser().parse(
                "{\"ExtQryMain2\":{\"@fs\":\"*\",\"title|eq\":\"x\"}}");
        BoundSql bs = sqlManager.generateQuerySql(cmd);
        String sql = strip(bs.getSql());
        assertTrue(sql.matches("select t\\d+\\.\\*,t\\d+\\.extra "
                + "from t_ext_qry_main2 t\\d+ "
                + "left join t_ext_qry_ext_c t\\d+ on t\\d+\\.id=t\\d+\\.id "
                + "where t\\d+\\.title=\\?"), sql);
        // 输出不含扩展表的 create_at/creator/del_status（避免覆盖主表审计值），主表全列由 t0.* 携带
        org.junit.jupiter.api.Assertions.assertFalse(sql.contains("extra create"));
        assertTrue(sql.contains("t_ext_qry_ext_c"));
    }

    @Test
    void foreignJoinAndExtensionCoexist() {
        QueryCommand cmd = new JsonTextQueryParser().parse(
                "{\"ExtQryMain\":{\"@fs\":\"title,ref(deptId) deptName,remark\",\"@order\":\"priority|-\",\"@p\":\"1,10\"}}");
        BoundPageSql bps = sqlManager.generatePageQuerySql(cmd);
        String sql = strip(bps.getBoundSql().getSql());
        // JOIN 子句顺序：外键 JOIN 在前（buildForeignJoins）、扩展在后（buildExtensionJoins）；
        // 别名编号按分配序（预热：主表→扩展一/二→外键表），与子句出现顺序无关
        assertTrue(sql.matches("select t\\d+\\.title,t\\d+\\.name deptName,t\\d+\\.remark "
                + "from t_ext_qry_main t\\d+ "
                + "left join t_ext_qry_dept t\\d+ on t\\d+\\.dept_id=t\\d+\\.id "
                + "left join t_ext_qry_ext_a t\\d+ on t\\d+\\.id=t\\d+\\.id "
                + "left join t_ext_qry_ext_b t\\d+ on t\\d+\\.id=t\\d+\\.order_id "
                + "order by t\\d+\\.priority desc limit 10 offset 0"), sql);
        String count = strip(bps.getCountSql());
        assertTrue(count.startsWith("select count(*) from ("), count);
        assertTrue(count.contains(" left join t_ext_qry_ext_a "), count);
        assertTrue(count.contains(" left join t_ext_qry_ext_b "), count);
        assertTrue(count.contains(" left join t_ext_qry_dept "), count);
    }

    /** 剥除标识符引用符（反引号/双引号/方括号），方言无关比较 */
    private static String strip(String sql) {
        return sql == null ? "" : sql.replaceAll("[`\"\\[\\]]", "");
    }

    // ===== 测试实体 =====

    @Getter
    @Setter
    @Entity(name = "ExtQryDept", table = "t_ext_qry_dept")
    public static class ExtQryDeptEntity extends IdEntity {
        @Col(name = "name", dataType = "VARCHAR", charMaxlength = 128)
        private String name;
    }

    @Getter
    @Setter
    @Entity(name = "ExtQryMain", table = "t_ext_qry_main")
    public static class ExtQryMainEntity extends IdEntity {
        @Col(name = "title", dataType = "VARCHAR", charMaxlength = 128)
        private String title;

        @Col(name = "dept_id", dataType = "VARCHAR", charMaxlength = 64)
        @ForeignKey(fTable = ExtQryDeptEntity.class)
        private String deptId;
    }

    @Getter
    @Setter
    @Entity(name = "ExtQryExtA", table = "t_ext_qry_ext_a")
    @ExtensionOf(ExtQryMainEntity.class)
    public static class ExtQryExtAEntity extends IdEntity {
        @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
        private String remark;

        @Col(name = "priority", dataType = "INT")
        private Integer priority;
    }

    @Getter
    @Setter
    @Entity(name = "ExtQryExtB", table = "t_ext_qry_ext_b")
    @ExtensionOf(value = ExtQryMainEntity.class, joinColumn = "order_id")
    public static class ExtQryExtBEntity extends IdEntity {
        @Col(name = "order_id", dataType = "VARCHAR", charMaxlength = 64)
        private String orderId;

        @Col(name = "invoice_title", dataType = "VARCHAR", charMaxlength = 255)
        private String invoiceTitle;

        @Col(name = "paid_amount", dataType = "DECIMAL", numericPrecision = 18, numericScale = 2)
        private BigDecimal paidAmount;
    }

    /** 主实体二：与扩展三共享同名审计字段（模拟继承审计基类的常态） */
    @Getter
    @Setter
    @Entity(name = "ExtQryMain2", table = "t_ext_qry_main2")
    public static class ExtQryMain2Entity extends IdEntity {
        @Col(name = "title", dataType = "VARCHAR", charMaxlength = 128)
        private String title;

        @Col(name = "create_at", dataType = "DATETIME")
        private String createAt;

        @Col(name = "creator", dataType = "VARCHAR", charMaxlength = 64)
        private String creator;

        @Col(name = "del_status", dataType = "INT")
        private Integer delStatus;
    }

    /** 扩展三：审计字段与主实体完全重名（常态场景），业务字段仅 extra */
    @Getter
    @Setter
    @Entity(name = "ExtQryExtC", table = "t_ext_qry_ext_c")
    @ExtensionOf(ExtQryMain2Entity.class)
    public static class ExtQryExtCEntity extends IdEntity {
        @Col(name = "extra", dataType = "VARCHAR", charMaxlength = 255)
        private String extra;

        @Col(name = "create_at", dataType = "DATETIME")
        private String createAt;

        @Col(name = "creator", dataType = "VARCHAR", charMaxlength = 64)
        private String creator;

        @Col(name = "del_status", dataType = "INT")
        private Integer delStatus;
    }
}
