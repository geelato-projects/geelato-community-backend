package cn.geelato.event.support.data;

import cn.geelato.datasource.spi.DynamicDataSourceDefinitionLoader;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

/**
 * 平台动态数据源定义加载器（企业共享数据适配）：SQL 与主服务
 * PlatformDynamicDataSourceDefinitionLoader 一致。不带组件 stereotype，由宿主显式装配。
 */
public class PlatformDynamicDataSourceLoader implements DynamicDataSourceDefinitionLoader {

    private static final String SQL_ALL = "SELECT * FROM platform_dev_db_connect";
    private static final String SQL_ONE = "SELECT * FROM platform_dev_db_connect WHERE id = ?";

    private final JdbcTemplate primaryJdbcTemplate;

    public PlatformDynamicDataSourceLoader(JdbcTemplate primaryJdbcTemplate) {
        this.primaryJdbcTemplate = primaryJdbcTemplate;
    }

    @Override
    public List<Map<String, Object>> loadAll() {
        return primaryJdbcTemplate.queryForList(SQL_ALL);
    }

    @Override
    public Map<String, Object> loadOne(String key) {
        List<Map<String, Object>> rows = primaryJdbcTemplate.queryForList(SQL_ONE, key);
        return rows.isEmpty() ? null : rows.get(0);
    }
}