package cn.geelato.event.support.data;

import cn.geelato.core.ds.spi.DataSourceDefinitionLoader;
import cn.geelato.core.orm.Dao;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

/**
 * 平台数据源定义加载器（企业共享数据适配）：SQL 与主服务 DefaultDataSourceDefinitionLoader 一致，
 * 显式绑定主库 JdbcTemplate，不随业务动态路由。不带组件 stereotype，由宿主显式装配。
 */
public class PlatformDataSourceDefinitionLoader implements DataSourceDefinitionLoader {

    private static final String SQL_CONNECT_LIST = "SELECT * FROM platform_dev_db_connect";
    private static final String SQL_CONNECT_ONE = "SELECT * FROM platform_dev_db_connect WHERE id = ?";

    private final JdbcTemplate primaryJdbcTemplate;

    public PlatformDataSourceDefinitionLoader(JdbcTemplate primaryJdbcTemplate) {
        this.primaryJdbcTemplate = primaryJdbcTemplate;
    }

    @Override
    public List<Map<String, Object>> load(Dao dao) {
        return primaryJdbcTemplate.queryForList(SQL_CONNECT_LIST);
    }

    @Override
    public Map<String, Object> loadOne(String key) {
        if (key == null) {
            return null;
        }
        List<Map<String, Object>> rows = primaryJdbcTemplate.queryForList(SQL_CONNECT_ONE, key);
        return rows.isEmpty() ? null : rows.get(0);
    }
}