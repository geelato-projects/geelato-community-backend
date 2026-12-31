package cn.geelato.core.sql;

import cn.geelato.core.SessionCtx;
import cn.geelato.core.ds.DataSourceManager;
import cn.geelato.core.ds.spi.DataSourceDefinitionLoader;
import cn.geelato.core.meta.MetaManager;
import cn.geelato.core.meta.model.entity.IdEntity;
import cn.geelato.core.mql.command.QueryCommand;
import cn.geelato.core.mql.command.SaveCommand;
import cn.geelato.core.mql.execute.BoundPageSql;
import cn.geelato.core.mql.execute.BoundSql;
import cn.geelato.core.mql.parser.JsonTextQueryParser;
import cn.geelato.core.mql.parser.JsonTextSaveParser;
import cn.geelato.core.mql.spi.MqlSaveFieldValueFillContext;
import cn.geelato.core.mql.spi.MqlSaveFieldValueFiller;
import cn.geelato.core.orm.Dao;
import cn.geelato.core.util.BeansUtils;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.ForeignKey;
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

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 特征基线：@ExtensionOf 扩展模型改造前，无扩展绑定实体的读写 SQL 与保存命令树行为快照。
 * 扩展模型改造全部完成后，本测试零修改必须仍全绿——零回归的机器证明。
 * SQL 断言统一剥除标识符引用符（方言无关）后精确比较；JOIN 别名编号因 provider 实例级
 * 别名表跨测试共享而用正则容忍（t\d+）。
 */
class ExtensionNoBindingRegressionTest {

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
        metaManager.parseOne(ExtRegDeptEntity.class);
        metaManager.parseOne(ExtRegUserEntity.class);
    }

    @AfterAll
    static void tearDown() {
        metaManager.removeOne("ExtRegDept");
        metaManager.removeOne("ExtRegUser");
    }

    @AfterEach
    void clearContext() {
        SecurityContext.clear();
        new BeansUtils().setApplicationContext(null);
    }

    // ===== 读：缺省 fields 输出裸 * =====

    @Test
    void mqlDefaultFieldsSelectStar() {
        QueryCommand cmd = new JsonTextQueryParser().parse("{\"ExtRegUser\":{\"name|contains\":\"a\"}}");
        BoundSql bs = sqlManager.generateQuerySql(cmd);
        String sql = strip(bs.getSql());
        assertTrue(sql.matches("select \\* from t_ext_reg_user where name like CONCAT\\('%',\\?,'%'\\)"), sql);
    }

    // ===== 读：显式字段，列名≠字段名时补别名 =====

    @Test
    void mqlExplicitFieldsAliasForUnequalColumn() {
        QueryCommand cmd = new JsonTextQueryParser().parse("{\"ExtRegUser\":{\"@fs\":\"id,name,deptId\",\"name|eq\":\"a\"}}");
        BoundSql bs = sqlManager.generateQuerySql(cmd);
        String sql = strip(bs.getSql());
        assertTrue(sql.matches("select id,name,dept_id deptId from t_ext_reg_user where name=\\?"), sql);
    }

    // ===== 读：外键 ref JOIN + 多字段排序 + 分页 + count 同构 =====

    @Test
    void mqlForeignRefJoinOrderPaging() {
        QueryCommand cmd = new JsonTextQueryParser().parse(
                "{\"ExtRegUser\":{\"@fs\":\"name,ref(deptId) deptName\",\"@order\":\"name|+,deptId|-\",\"@p\":\"1,10\"}}");
        BoundPageSql bps = sqlManager.generatePageQuerySql(cmd);
        String sql = strip(bps.getBoundSql().getSql());
        assertTrue(sql.matches("select t\\d+\\.name,t\\d+\\.name deptName from t_ext_reg_user t\\d+ "
                + "left join t_ext_reg_dept t\\d+ on t\\d+\\.dept_id=t\\d+\\.id "
                + "order by t\\d+\\.name asc,t\\d+\\.dept_id desc limit 10 offset 0"), sql);
        String count = strip(bps.getCountSql());
        // 现状：count 与主查询同构但不含 order by / limit
        assertTrue(count.matches("select count\\(\\*\\) from \\(select t\\d+\\.name,t\\d+\\.name deptName from t_ext_reg_user t\\d+ "
                + "left join t_ext_reg_dept t\\d+ on t\\d+\\.dept_id=t\\d+\\.id\\) t"), count);
    }

    // ===== 读：无绑定时未知过滤字段保持硬失败 =====

    @Test
    void unknownFilterFieldStillHardFails() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> new JsonTextQueryParser().parse("{\"ExtRegUser\":{\"notExistField|eq\":\"x\"}}"));
        assertTrue(ex.getMessage().contains("notExistField"), ex.getMessage());
    }

    // ===== 写：保存命令树（无子实体） =====

    @Test
    void saveCommandTreePlain() {
        registerFiller();
        SaveCommand cmd = new JsonTextSaveParser().parse("{\"ExtRegUser\":{\"name\":\"u1\"}}", new SessionCtx());
        assertEquals("ExtRegUser", cmd.getEntityName());
        assertNotNull(cmd.getPK());
        assertEquals("u1", cmd.getValueMap().get("name"));
        assertTrue(cmd.getCommands().isEmpty());
    }

    // ===== 写：#子实体命令树 =====

    @Test
    void saveCommandTreeSubEntity() {
        registerFiller();
        SaveCommand cmd = new JsonTextSaveParser().parse(
                "{\"ExtRegUser\":{\"name\":\"u1\",\"#ExtRegDept\":{\"name\":\"d1\"}}}", new SessionCtx());
        assertEquals(1, cmd.getCommands().size());
        SaveCommand sub = cmd.getCommands().get(0);
        assertEquals("ExtRegDept", sub.getEntityName());
        assertSame(cmd, sub.getParentCommand());
        assertEquals("d1", sub.getValueMap().get("name"));
    }

    // ===== 写：insert / update SQL 文本 =====

    @Test
    void insertAndUpdateSqlText() {
        registerFiller();
        SaveCommand insert = new JsonTextSaveParser().parse("{\"ExtRegUser\":{\"name\":\"u1\"}}", new SessionCtx());
        BoundSql ibs = sqlManager.generateSaveSql(insert);
        String isql = strip(ibs.getSql());
        // 现状：insert 覆盖实体全部列（含未赋值的 dept_id），列序不保证
        assertTrue(isql.matches("insert into t_ext_reg_user\\((id|name|dept_id)(,(id|name|dept_id))*\\) values \\(\\?,\\?,\\?\\)"), isql);
        assertEquals(3, ibs.getParams().length);

        SaveCommand update = new JsonTextSaveParser().parse("{\"ExtRegUser\":{\"id\":\"1001\",\"name\":\"u2\"}}", new SessionCtx());
        BoundSql ubs = sqlManager.generateSaveSql(update);
        String usql = strip(ubs.getSql());
        assertTrue(usql.matches("update t_ext_reg_user set name=\\? where id=\\?"), usql);
        assertEquals(2, ubs.getParams().length);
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

    /** 剥除标识符引用符（反引号/双引号/方括号），方言无关比较 */
    private static String strip(String sql) {
        return sql == null ? "" : sql.replaceAll("[`\"\\[\\]]", "");
    }

    @Getter
    @Setter
    @Entity(name = "ExtRegDept", table = "t_ext_reg_dept")
    public static class ExtRegDeptEntity extends IdEntity {
        @Col(name = "name", dataType = "VARCHAR", charMaxlength = 128)
        private String name;
    }

    @Getter
    @Setter
    @Entity(name = "ExtRegUser", table = "t_ext_reg_user")
    public static class ExtRegUserEntity extends IdEntity {
        @Col(name = "name", dataType = "VARCHAR", charMaxlength = 128)
        private String name;

        @Col(name = "dept_id", dataType = "VARCHAR", charMaxlength = 64)
        @ForeignKey(fTable = ExtRegDeptEntity.class)
        private String deptId;
    }
}
