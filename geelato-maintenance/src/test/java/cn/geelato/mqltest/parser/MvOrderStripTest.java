package cn.geelato.mqltest.parser;

import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.EntityMeta;
import cn.geelato.core.mql.MqlQueryProcessor;
import cn.geelato.core.mql.execute.BoundPageSql;
import cn.geelato.mqltest.support.MqlTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 物化视图实体的 MQL 预处理回归（JsonTextQueryParser#stripNonExistentFields）：
 * 实体标记为 materialized 后，@order 字段提取必须按 {@code field|+/-} 格式切分，
 * 存在的排序段保留、不存在的段移除——不能因整串包含 {@code |} 而把排序静默丢弃。
 */
class MvOrderStripTest extends MqlTestSupport {

    private String originalTableType;

    @BeforeEach
    void markEntityAsMaterialized() {
        EntityMeta em = MetaManager.singleInstance().getByEntityName(ENTITY_ORDER);
        originalTableType = em.getTableMeta().getTableType();
        em.getTableMeta().setTableType("materialized");
    }

    @AfterEach
    void restoreEntity() {
        EntityMeta em = MetaManager.singleInstance().getByEntityName(ENTITY_ORDER);
        em.getTableMeta().setTableType(originalTableType);
        getEntityMetaWithMySqlType(ENTITY_ORDER);
    }

    private BoundPageSql process(String mql) {
        return MqlQueryProcessor.getInstance().process(mql).getBoundPageSql();
    }

    private static String mql(String body) {
        return "{\"" + ENTITY_ORDER + "\":" + body + "}";
    }

    @Test
    @DisplayName("物化视图实体：@order field|- 保留，生成 order by ... desc")
    void mvEntityKeepsOrder() {
        BoundPageSql sql = process(mql("{\"@order\":\"orderNo|-\",\"@p\":\"1,15\"}"));
        String main = sql.getBoundSql().getSql().toLowerCase();
        assertTrue(main.contains("order by"), main);
        assertTrue(main.contains("order_no"), main);
        assertTrue(main.contains("desc"), main);
        assertTrue(main.contains("limit"), main);
    }

    @Test
    @DisplayName("物化视图实体：@order 字段不存在时才移除排序")
    void mvEntityDropsMissingOrderField() {
        BoundPageSql sql = process(mql("{\"@order\":\"notExistField|-\",\"@p\":\"1,15\"}"));
        assertFalse(sql.getBoundSql().getSql().toLowerCase().contains("order by"),
                sql.getBoundSql().getSql());
    }

    @Test
    @DisplayName("物化视图实体：多段排序中仅移除不存在的段，保留存在的段")
    void mvEntityPartialOrderKept() {
        BoundPageSql sql = process(mql("{\"@order\":\"orderNo|+,notExistField|-\",\"@p\":\"1,15\"}"));
        String main = sql.getBoundSql().getSql().toLowerCase();
        assertTrue(main.contains("order by"), main);
        assertTrue(main.contains("order_no"), main);
        assertFalse(main.contains("not_exist"), main);
    }
}
