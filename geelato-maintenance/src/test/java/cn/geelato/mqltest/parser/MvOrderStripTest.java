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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 物化视图实体的 MQL 解析回归：物化视图与普通视图/表走同一条解析链路，
 * 不做字段剥离预处理——@order / 过滤条件的字段校验由正常验证逻辑处理，
 * 字段不存在时明确报错（而非静默移除导致排序/过滤失效）。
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
    @DisplayName("物化视图实体：@order field|- 正常生成 order by ... desc")
    void mvEntityKeepsOrder() {
        BoundPageSql sql = process(mql("{\"@order\":\"orderNo|-\",\"@p\":\"1,15\"}"));
        String main = sql.getBoundSql().getSql().toLowerCase();
        assertTrue(main.contains("order by"), main);
        assertTrue(main.contains("order_no"), main);
        assertTrue(main.contains("desc"), main);
        assertTrue(main.contains("limit"), main);
    }

    @Test
    @DisplayName("物化视图实体：@order 字段不存在时明确报错，不静默移除")
    void mvEntityRejectsMissingOrderField() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> process(mql("{\"@order\":\"notExistField|-\",\"@p\":\"1,15\"}")));
        assertTrue(ex.getMessage().contains("notExistField"), ex.getMessage());
    }

    @Test
    @DisplayName("物化视图实体：过滤条件字段不存在时同样明确报错")
    void mvEntityRejectsMissingFilterField() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> process(mql("{\"notExistField|eq\":\"1\",\"@p\":\"1,15\"}")));
        assertTrue(ex.getMessage().contains("notExistField"), ex.getMessage());
    }

    @Test
    @DisplayName("物化视图实体：普通过滤条件与排序组合正常生效")
    void mvEntityAuditFieldFilterWorks() {
        BoundPageSql sql = process(mql("{\"status|eq\":\"0\",\"@order\":\"orderNo|-\",\"@p\":\"1,15\"}"));
        String main = sql.getBoundSql().getSql().toLowerCase();
        assertTrue(main.contains("status"), main);
        assertTrue(main.contains("order by"), main);
        assertTrue(main.contains("order_no"), main);
    }
}
