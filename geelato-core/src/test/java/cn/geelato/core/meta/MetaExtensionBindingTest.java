package cn.geelato.core.meta;

import cn.geelato.core.meta.model.entity.EntityMeta;
import cn.geelato.core.meta.model.entity.IdEntity;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.ExtensionOf;
import cn.geelato.lang.meta.ForeignKey;
import lombok.Getter;
import lombok.Setter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @ExtensionOf 扩展模型绑定注册：绑定成立/joinColumn 归一化/pending 消费/
 * 五类硬失败校验（跨库、字段重名、外键同表双语义、joinColumn 缺失、链式）/removeOne 清理。
 */
class MetaExtensionBindingTest {

    private final MetaManager metaManager = MetaManager.singleInstance();

    @AfterEach
    void cleanUp() {
        metaManager.removeOne("ExtBindMain");
        metaManager.removeOne("ExtBindMain2");
        metaManager.removeOne("ExtBindMainDsA");
        metaManager.removeOne("ExtBindExt");
        metaManager.removeOne("ExtBindExtFk");
        metaManager.removeOne("ExtBindExtDsB");
        metaManager.removeOne("ExtBindExtDup");
        metaManager.removeOne("ExtBindMain3");
        metaManager.removeOne("ExtBindTarget");
        metaManager.removeOne("ExtBindExtBadCol");
        metaManager.removeOne("ExtBindChainA");
        metaManager.removeOne("ExtBindChainB");
    }

    @Test
    void bindingEstablishedWithSharedPrimaryKeyDefault() {
        metaManager.parseOne(ExtBindMainEntity.class);
        metaManager.parseOne(ExtBindExtEntity.class);
        List<EntityMeta> bindings = metaManager.getExtensionBindings("ExtBindMain");
        assertEquals(1, bindings.size());
        assertEquals("ExtBindExt", bindings.get(0).getEntityName());
        // joinColumn 缺省 "id"，归一化为主键列名
        assertEquals("id", bindings.get(0).getExtensionJoinColumn());
        // 主实体元数据保持零侵入：无扩展信息、无扩展字段
        EntityMeta main = metaManager.getByEntityName("ExtBindMain");
        assertNull(main.getExtensionOfEntityName());
        assertNull(main.getFieldMeta("remark"));
    }

    @Test
    void foreignKeyColumnNormalizedToColumnName() {
        metaManager.parseOne(ExtBindMain2Entity.class);
        metaManager.parseOne(ExtBindExtFkEntity.class);
        List<EntityMeta> bindings = metaManager.getExtensionBindings("ExtBindMain2");
        assertEquals(1, bindings.size());
        assertEquals("order_id", bindings.get(0).getExtensionJoinColumn());
    }

    @Test
    void pendingConsumedWhenMainRegistersLater() {
        // 扩展先注册（主未注册）→ 挂 pending，绑定不可见
        metaManager.parseOne(ExtBindExtEntity.class);
        assertTrue(metaManager.getExtensionBindings("ExtBindMain").isEmpty());
        // 主注册后消费 pending，绑定成立
        metaManager.parseOne(ExtBindMainEntity.class);
        assertEquals(1, metaManager.getExtensionBindings("ExtBindMain").size());
    }

    @Test
    void crossConnectIdHardFails() {
        metaManager.parseOne(ExtBindMainDsAEntity.class);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> metaManager.parseOne(ExtBindExtDsBEntity.class));
        assertTrue(ex.getMessage().contains("不在同一数据源"), ex.getMessage());
        assertTrue(metaManager.getExtensionBindings("ExtBindMainDsA").isEmpty());
    }

    @Test
    void fieldConflictGovernedByMain() {
        // 与主实体重名的字段（如审计列）不硬失败：归主实体管辖（不参与读合并输出），绑定正常成立
        metaManager.parseOne(ExtBindMainEntity.class);
        metaManager.parseOne(ExtBindExtDupEntity.class);
        List<EntityMeta> bindings = metaManager.getExtensionBindings("ExtBindMain");
        assertEquals(1, bindings.size());
        assertEquals("ExtBindExtDup", bindings.get(0).getEntityName());
        // 元数据保留重名字段（逻辑删除/审计填充依赖其存在），字段查找仍命中
        assertNotNull(bindings.get(0).getFieldMeta("name"));
    }

    @Test
    void foreignKeyTargetCannotAlsoBeExtension() {
        metaManager.parseOne(ExtBindMain3Entity.class);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> metaManager.parseOne(ExtBindTargetEntity.class));
        assertTrue(ex.getMessage().contains("二选一"), ex.getMessage());
    }

    @Test
    void missingJoinColumnHardFails() {
        metaManager.parseOne(ExtBindMainEntity.class);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> metaManager.parseOne(ExtBindExtBadColEntity.class));
        assertTrue(ex.getMessage().contains("not_exist_col"), ex.getMessage());
    }

    @Test
    void chainedExtensionHardFails() {
        metaManager.parseOne(ExtBindMainEntity.class);
        metaManager.parseOne(ExtBindChainAEntity.class);
        assertEquals(1, metaManager.getExtensionBindings("ExtBindMain").size());
        // 扩展的扩展：bindExtension 时主实体自身已是扩展 → 链式禁止
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> metaManager.parseOne(ExtBindChainBEntity.class));
        assertTrue(ex.getMessage().contains("链式"), ex.getMessage());
    }

    @Test
    void removeOneClearsBindingsBothDirections() {
        metaManager.parseOne(ExtBindMainEntity.class);
        metaManager.parseOne(ExtBindExtEntity.class);
        assertEquals(1, metaManager.getExtensionBindings("ExtBindMain").size());
        // 移除扩展：从绑定列表摘除
        metaManager.removeOne("ExtBindExt");
        assertTrue(metaManager.getExtensionBindings("ExtBindMain").isEmpty());
        // 重新注册扩展后再移除主：整组绑定清除
        metaManager.parseOne(ExtBindExtEntity.class);
        assertEquals(1, metaManager.getExtensionBindings("ExtBindMain").size());
        metaManager.removeOne("ExtBindMain");
        assertTrue(metaManager.getExtensionBindings("ExtBindMain").isEmpty());
        // 主实体重新注册：pending 已清，不复活旧绑定
        metaManager.parseOne(ExtBindMainEntity.class);
        assertTrue(metaManager.getExtensionBindings("ExtBindMain").isEmpty());
    }

    @Test
    void findExtensionEntityResolvesFieldOwner() {
        metaManager.parseOne(ExtBindMainEntity.class);
        metaManager.parseOne(ExtBindExtEntity.class);
        EntityMeta owner = metaManager.findExtensionEntity("ExtBindMain", "remark");
        assertNotNull(owner);
        assertEquals("ExtBindExt", owner.getEntityName());
        assertNull(metaManager.findExtensionEntity("ExtBindMain", "name"));
        assertNull(metaManager.findExtensionEntity("ExtBindMain", "notExist"));
        assertNull(metaManager.findExtensionEntity("noBindingEntity", "remark"));
    }

    // ===== 测试实体 =====

    @Getter
    @Setter
    @Entity(name = "ExtBindMain", table = "t_ext_bind_main")
    public static class ExtBindMainEntity extends IdEntity {
        @Col(name = "name", dataType = "VARCHAR", charMaxlength = 128)
        private String name;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindExt", table = "t_ext_bind_ext")
    @ExtensionOf(ExtBindMainEntity.class)
    public static class ExtBindExtEntity extends IdEntity {
        @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
        private String remark;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindMain2", table = "t_ext_bind_main2")
    public static class ExtBindMain2Entity extends IdEntity {
        @Col(name = "title", dataType = "VARCHAR", charMaxlength = 128)
        private String title;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindExtFk", table = "t_ext_bind_ext_fk")
    @ExtensionOf(value = ExtBindMain2Entity.class, joinColumn = "order_id")
    public static class ExtBindExtFkEntity extends IdEntity {
        @Col(name = "order_id", dataType = "VARCHAR", charMaxlength = 64)
        private String orderId;

        @Col(name = "invoice_title", dataType = "VARCHAR", charMaxlength = 255)
        private String invoiceTitle;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindMainDsA", table = "t_ext_bind_main_ds_a", connectId = "ds-ext-a")
    public static class ExtBindMainDsAEntity extends IdEntity {
        @Col(name = "name", dataType = "VARCHAR", charMaxlength = 128)
        private String name;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindExtDsB", table = "t_ext_bind_ext_ds_b", connectId = "ds-ext-b")
    @ExtensionOf(ExtBindMainDsAEntity.class)
    public static class ExtBindExtDsBEntity extends IdEntity {
        @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
        private String remark;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindExtDup", table = "t_ext_bind_ext_dup")
    @ExtensionOf(ExtBindMainEntity.class)
    public static class ExtBindExtDupEntity extends IdEntity {
        @Col(name = "dup_name", dataType = "VARCHAR", charMaxlength = 255)
        private String name;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindMain3", table = "t_ext_bind_main3")
    public static class ExtBindMain3Entity extends IdEntity {
        @Col(name = "name", dataType = "VARCHAR", charMaxlength = 128)
        private String name;

        @Col(name = "target_id", dataType = "VARCHAR", charMaxlength = 64)
        @ForeignKey(fTable = ExtBindTargetEntity.class)
        private String targetId;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindTarget", table = "t_ext_bind_target")
    @ExtensionOf(ExtBindMain3Entity.class)
    public static class ExtBindTargetEntity extends IdEntity {
        @Col(name = "extra", dataType = "VARCHAR", charMaxlength = 255)
        private String extra;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindExtBadCol", table = "t_ext_bind_ext_bad")
    @ExtensionOf(value = ExtBindMainEntity.class, joinColumn = "not_exist_col")
    public static class ExtBindExtBadColEntity extends IdEntity {
        @Col(name = "remark", dataType = "VARCHAR", charMaxlength = 255)
        private String remark;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindChainA", table = "t_ext_bind_chain_a")
    @ExtensionOf(ExtBindMainEntity.class)
    public static class ExtBindChainAEntity extends IdEntity {
        @Col(name = "level1", dataType = "VARCHAR", charMaxlength = 255)
        private String level1;
    }

    @Getter
    @Setter
    @Entity(name = "ExtBindChainB", table = "t_ext_bind_chain_b")
    @ExtensionOf(ExtBindChainAEntity.class)
    public static class ExtBindChainBEntity extends IdEntity {
        @Col(name = "level2", dataType = "VARCHAR", charMaxlength = 255)
        private String level2;
    }
}
