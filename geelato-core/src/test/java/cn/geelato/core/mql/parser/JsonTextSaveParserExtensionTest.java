package cn.geelato.core.mql.parser;

import cn.geelato.core.SessionCtx;
import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.IdEntity;
import cn.geelato.core.mql.command.CommandType;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.mql.spi.MqlSaveFieldValueFillContext;
import cn.geelato.core.mql.spi.MqlSaveFieldValueFiller;
import cn.geelato.core.util.BeansUtils;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.ExtensionOf;
import cn.geelato.security.SecurityContext;
import cn.geelato.security.Tenant;
import cn.geelato.security.User;
import lombok.Getter;
import lombok.Setter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @ExtensionOf 写联动拆分：主实体值集中扩展字段按扩展分组生成联动子命令
 * （Insert 关联列=主键字面值；Update where 关联列=主键值；upsert 标志置位；
 * 无扩展字段不生成子命令；无绑定实体命令树与现状一致）。
 */
class JsonTextSaveParserExtensionTest {

    private static final MetaManager metaManager = MetaManager.singleInstance();

    @BeforeAll
    static void setUp() {
        metaManager.parseOne(ExtSavMainEntity.class);
        metaManager.parseOne(ExtSavExtAEntity.class);
        metaManager.parseOne(ExtSavExtBEntity.class);
    }

    @AfterAll
    static void tearDown() {
        metaManager.removeOne("ExtSavMain");
        metaManager.removeOne("ExtSavExtA");
        metaManager.removeOne("ExtSavExtB");
    }

    @AfterEach
    void clearContext() {
        SecurityContext.clear();
        new BeansUtils().setApplicationContext(null);
    }

    @Test
    void insertSplitIntoTwoExtensionSubCommands() {
        registerFiller();
        SaveCommand cmd = new JsonTextSaveParser().parse(
                "{\"ExtSavMain\":{\"title\":\"t1\",\"remark\":\"r1\",\"priority\":3,"
                        + "\"invoiceTitle\":\"inv\",\"paidAmount\":120.5}}",
                new SessionCtx());
        assertEquals(CommandType.Insert, cmd.getCommandType());
        assertTrue(cmd.isHasExtensionCommands());
        assertNotNull(cmd.getPK());
        // 主命令只含主实体字段（扩展字段被拆出）
        assertEquals("t1", cmd.getValueMap().get("title"));
        assertNull(cmd.getValueMap().get("remark"));
        assertNull(cmd.getValueMap().get("invoiceTitle"));
        assertEquals(2, cmd.getCommands().size());

        // 扩展一（共享主键）：Insert，关联列 id=主键字面值，PK 对齐
        SaveCommand subA = cmd.getCommands().get(0);
        assertEquals("ExtSavExtA", subA.getEntityName());
        assertSame(cmd, subA.getParentCommand());
        assertEquals(CommandType.Insert, subA.getCommandType());
        assertTrue(subA.isUpsertOnZeroUpdate());
        assertEquals("r1", subA.getValueMap().get("remark"));
        // 现状语义：JSON 数值经 jo.getString 转 String（主实体路径同款），类型由执行层处理
        assertEquals("3", subA.getValueMap().get("priority"));
        assertEquals(cmd.getPK(), subA.getValueMap().get("id"));
        assertEquals(cmd.getPK(), subA.getPK());

        // 扩展二（外键列模式）：Insert，关联列 orderId=主键字面值
        SaveCommand subB = cmd.getCommands().get(1);
        assertEquals("ExtSavExtB", subB.getEntityName());
        assertEquals(CommandType.Insert, subB.getCommandType());
        assertTrue(subB.isUpsertOnZeroUpdate());
        assertEquals("inv", subB.getValueMap().get("invoiceTitle"));
        assertEquals("120.5", subB.getValueMap().get("paidAmount"));
        assertEquals(cmd.getPK(), subB.getValueMap().get("orderId"));
    }

    @Test
    void updateSubCommandUsesJoinColumnWhere() {
        registerFiller();
        SaveCommand cmd = new JsonTextSaveParser().parse(
                "{\"ExtSavMain\":{\"id\":\"1001\",\"title\":\"t2\",\"remark\":\"r2\"}}", new SessionCtx());
        assertEquals(CommandType.Update, cmd.getCommandType());
        assertTrue(cmd.isHasExtensionCommands());
        assertEquals(1, cmd.getCommands().size());

        SaveCommand subA = cmd.getCommands().get(0);
        assertEquals(CommandType.Update, subA.getCommandType());
        assertTrue(subA.isUpsertOnZeroUpdate());
        // where 关联列 = 主键值；set 仅扩展字段（不改关联列）
        assertEquals("1001", subA.getWhere().getFilters().get(0).getValue());
        assertEquals("r2", subA.getValueMap().get("remark"));
        assertNull(subA.getValueMap().get("id"));
    }

    @Test
    void noExtensionFieldsNoSubCommand() {
        registerFiller();
        SaveCommand cmd = new JsonTextSaveParser().parse(
                "{\"ExtSavMain\":{\"title\":\"t3\"}}", new SessionCtx());
        assertTrue(cmd.getCommands().isEmpty());
        assertFalse(cmd.isHasExtensionCommands());
        assertEquals("t3", cmd.getValueMap().get("title"));
    }

    @Test
    void partialExtensionFieldsOnlyThatExtensionSubCommand() {
        registerFiller();
        SaveCommand cmd = new JsonTextSaveParser().parse(
                "{\"ExtSavMain\":{\"title\":\"t4\",\"invoiceTitle\":\"only-b\"}}", new SessionCtx());
        assertEquals(1, cmd.getCommands().size());
        assertEquals("ExtSavExtB", cmd.getCommands().get(0).getEntityName());
    }

    private void registerFiller() {
        StaticApplicationContext applicationContext = new StaticApplicationContext();
        applicationContext.getBeanFactory().registerSingleton("filler", new MqlSaveFieldValueFiller() {
            @Override
            public boolean isEnabled() {
                return false;
            }

            @Override
            public void fill(MqlSaveFieldValueFillContext context) {
            }
        });
        new BeansUtils().setApplicationContext(applicationContext);
        User user = new User();
        user.setUserId("U1001");
        user.setUserName("core-tester");
        SecurityContext.setCurrentUser(user);
        SecurityContext.setCurrentTenant(new Tenant("geelato"));
    }

    // ===== 测试实体 =====

    @Getter
    @Setter
    @Entity(name = "ExtSavMain", table = "t_ext_sav_main")
    public static class ExtSavMainEntity extends IdEntity {
        @Col(name = "title", dataType = "VARCHAR", charMaxlength = 128)
        private String title;
    }

    @Getter
    @Setter
    @Entity(name = "ExtSavExtA", table = "t_ext_sav_ext_a")
    @ExtensionOf(ExtSavMainEntity.class)
    public static class ExtSavExtAEntity extends IdEntity {
        @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
        private String remark;

        @Col(name = "priority", dataType = "INT")
        private Integer priority;
    }

    @Getter
    @Setter
    @Entity(name = "ExtSavExtB", table = "t_ext_sav_ext_b")
    @ExtensionOf(value = ExtSavMainEntity.class, joinColumn = "order_id")
    public static class ExtSavExtBEntity extends IdEntity {
        @Col(name = "order_id", dataType = "VARCHAR", charMaxlength = 64)
        private String orderId;

        @Col(name = "invoice_title", dataType = "VARCHAR", charMaxlength = 255)
        private String invoiceTitle;

        @Col(name = "paid_amount", dataType = "DECIMAL", numericPrecision = 18, numericScale = 2)
        private Double paidAmount;
    }
}
