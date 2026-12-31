package cn.geelato.core.sql;

import cn.geelato.core.SessionCtx;
import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.IdEntity;
import cn.geelato.core.mql.command.CommandType;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.mql.filter.FilterGroup;
import cn.geelato.core.mql.parser.JsonTextQueryParser;
import cn.geelato.core.mql.parser.JsonTextSaveParser;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.DeleteMode;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.ExtensionOf;
import lombok.Getter;
import lombok.Setter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 扩展模型（@ExtensionOf）独立读写门禁：扩展实体不可作为独立实体读写（与外键目标的本质区别——
 * 扩展表无独立生命周期），只能随主实体联动读写。覆盖 MQL 查询/保存/删除、dao model 级、
 * fluent/gql 命令级全通道；联动内部（级联删除/联动子命令保存）放行。
 */
class ExtensionEntityAccessGuardTest {

    private static final MetaManager metaManager = MetaManager.singleInstance();
    private static final SqlManager sqlManager = SqlManager.singleInstance();

    @BeforeAll
    static void setUp() {
        metaManager.parseOne(ExtGdMainEntity.class);
        metaManager.parseOne(ExtGdExtEntity.class);
    }

    @AfterAll
    static void tearDown() {
        metaManager.removeOne("ExtGdMain");
        metaManager.removeOne("ExtGdExt");
    }

    @Test
    void mqlQueryExtensionEntityRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new JsonTextQueryParser().parse("{\"ExtGdExt\":{\"remark|eq\":\"x\"}}"));
        assertTrue(ex.getMessage().contains("不支持独立查询") || ex.getMessage().contains("请通过主实体"), ex.getMessage());
    }

    @Test
    void mqlSaveExtensionEntityRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new JsonTextSaveParser().parse("{\"ExtGdExt\":{\"remark\":\"x\"}}", new SessionCtx()));
        assertTrue(ex.getMessage().contains("请通过主实体"), ex.getMessage());
    }

    @Test
    void gqlDeleteExtensionEntityRejected() {
        FilterGroup fg = new FilterGroup().addFilter("id", "1");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sqlManager.generateDeleteSql("ExtGdExt", fg));
        assertTrue(ex.getMessage().contains("请通过主实体"), ex.getMessage());
    }

    @Test
    void daoModelLevelQueryRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sqlManager.generateQueryForListSql(ExtGdExtEntity.class, null, null));
        assertTrue(ex.getMessage().contains("不支持独立查询"), ex.getMessage());
    }

    @Test
    void commandLevelQueryAndSaveRejected() {
        QueryCommand queryCommand = new QueryCommand();
        queryCommand.setEntityName("ExtGdExt");
        IllegalArgumentException qe = assertThrows(IllegalArgumentException.class,
                () -> sqlManager.generateQuerySql(queryCommand));
        assertTrue(qe.getMessage().contains("不支持独立查询"), qe.getMessage());

        SaveCommand saveCommand = new SaveCommand();
        saveCommand.setEntityName("ExtGdExt");
        saveCommand.setCommandType(CommandType.Insert);
        IllegalArgumentException se = assertThrows(IllegalArgumentException.class,
                () -> sqlManager.generateSaveSql(saveCommand));
        assertTrue(se.getMessage().contains("不支持独立保存"), se.getMessage());
    }

    @Test
    void cascadeDeleteAndLinkedSubCommandUnaffected() {
        // 级联删除专用入口（主实体删除联动）不受门禁影响，产出逻辑删除 SQL（扩展实体声明了 LOGIC + del_status）
        FilterGroup fg = new FilterGroup().addFilter("id", "1001");
        BoundSql bs = sqlManager.generateExtensionCascadeDeleteSql("ExtGdExt", fg);
        assertTrue(bs.getSql().toLowerCase().startsWith("update"), bs.getSql());
        assertTrue(bs.getSql().contains("del_status"), bs.getSql());

        // 联动子命令（upsertOnZeroUpdate 标志）保存放行
        SaveCommand linked = new SaveCommand();
        linked.setEntityName("ExtGdExt");
        linked.setCommandType(CommandType.Insert);
        linked.setUpsertOnZeroUpdate(true);
        java.util.Map<String, Object> valueMap = new java.util.HashMap<>();
        valueMap.put("remark", "r");
        linked.setValueMap(valueMap);
        linked.setFields(new String[]{"remark"});
        BoundSql linkedBs = sqlManager.generateSaveSql(linked);
        assertTrue(linkedBs.getSql().toLowerCase().startsWith("insert into t_ext_gd_ext"), linkedBs.getSql());

        // 主实体正常读写不受影响
        QueryCommand mainQuery = new QueryCommand();
        mainQuery.setEntityName("ExtGdMain");
        BoundSql mainBs = sqlManager.generateQuerySql(mainQuery);
        assertTrue(mainBs.getSql().contains("t_ext_gd_ext"), mainBs.getSql());
    }

    // ===== 测试实体 =====

    @Getter
    @Setter
    @Entity(name = "ExtGdMain", table = "t_ext_gd_main")
    public static class ExtGdMainEntity extends IdEntity {
        @Col(name = "title", dataType = "VARCHAR", charMaxlength = 128)
        private String title;
    }

    @Getter
    @Setter
    @Entity(name = "ExtGdExt", table = "t_ext_gd_ext", deleteMode = DeleteMode.LOGIC)
    @ExtensionOf(ExtGdMainEntity.class)
    public static class ExtGdExtEntity extends IdEntity {
        @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
        private String remark;

        @Col(name = "del_status", dataType = "INT")
        private Integer delStatus;
    }
}
