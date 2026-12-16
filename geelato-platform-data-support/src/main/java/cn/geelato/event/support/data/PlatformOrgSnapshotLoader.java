package cn.geelato.event.support.data;

import cn.geelato.security.Org;
import cn.geelato.security.OrgSnapshot;
import cn.geelato.security.OrgSnapshotLoader;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台组织快照加载器（企业共享数据适配）：SQL 与主服务 DBOrgSnapshotLoader 完全一致。
 * 不带组件 stereotype，由宿主显式装配。
 */
public class PlatformOrgSnapshotLoader implements OrgSnapshotLoader {

    private final JdbcTemplate platformJdbcTemplate;

    public PlatformOrgSnapshotLoader(JdbcTemplate platformJdbcTemplate) {
        this.platformJdbcTemplate = platformJdbcTemplate;
    }

    @Override
    public OrgSnapshot load() {
        List<Org> list = platformJdbcTemplate.query(
                "select id, pid, name, tenant_code, type, code, extend_id from platform_org where del_status = 0",
                (rs, rowNum) -> {
                    Org o = new Org();
                    o.setOrgId(rs.getString("id"));
                    o.setPid(rs.getString("pid"));
                    o.setName(rs.getString("name"));
                    o.setTenantCode(rs.getString("tenant_code"));
                    o.setType(getSafeString(rs, "type"));
                    o.setCode(getSafeString(rs, "code"));
                    o.setExtendId(getSafeString(rs, "extend_id"));
                    return o;
                }
        );
        Map<String, Org> orgById = new LinkedHashMap<>();
        for (Org o : list) {
            if (o.getOrgId() != null && !o.getOrgId().isEmpty()) {
                orgById.put(o.getOrgId(), o);
            }
        }
        return OrgSnapshot.from(orgById);
    }

    private String getSafeString(java.sql.ResultSet rs, String column) {
        try {
            return rs.getString(column);
        } catch (Exception e) {
            return null;
        }
    }
}