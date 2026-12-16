package cn.geelato.event.support.data;

import cn.geelato.security.OrgRole;
import cn.geelato.security.Role;
import cn.geelato.security.RoleSnapshot;
import cn.geelato.security.RoleSnapshotLoader;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台角色快照加载器（企业共享数据适配）：platform_role + platform_org_r_role，
 * SQL 与主服务 DBRoleSnapshotLoader 完全一致。不带组件 stereotype，由宿主显式装配。
 */
public class PlatformRoleSnapshotLoader implements RoleSnapshotLoader {

    private static final String SQL_ROLES =
            "SELECT id, code, name, type, tenant_code FROM platform_role WHERE del_status = 0";

    private static final String SQL_ORG_ROLES =
            "SELECT org_id, role_id FROM platform_org_r_role WHERE del_status = 0";

    private final JdbcTemplate jdbcTemplate;

    public PlatformRoleSnapshotLoader(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public RoleSnapshot load() {
        Map<String, Role> roleById = new LinkedHashMap<>();
        List<Role> roles = jdbcTemplate.query(SQL_ROLES, (rs, rowNum) -> {
            Role role = new Role();
            role.setId(trimToNull(rs.getString("id")));
            role.setCode(trimToNull(rs.getString("code")));
            role.setName(trimToNull(rs.getString("name")));
            role.setType(trimToNull(rs.getString("type")));
            role.setTenantCode(trimToNull(rs.getString("tenant_code")));
            return role;
        });
        for (Role role : roles) {
            if (role.getId() != null) {
                roleById.put(role.getId(), role);
            }
        }

        Map<String, List<OrgRole>> orgRolesByOrgId = new LinkedHashMap<>();
        jdbcTemplate.query(SQL_ORG_ROLES, rs -> {
            String orgId = trimToNull(rs.getString("org_id"));
            Role role = roleById.get(trimToNull(rs.getString("role_id")));
            if (orgId == null || role == null) {
                return;
            }
            OrgRole orgRole = new OrgRole();
            copyRole(role, orgRole);
            orgRole.setOrgId(orgId);
            orgRolesByOrgId.computeIfAbsent(orgId, k -> new ArrayList<>()).add(orgRole);
        });

        return RoleSnapshot.from(roleById, orgRolesByOrgId);
    }

    private void copyRole(Role source, Role target) {
        target.setId(source.getId());
        target.setCode(source.getCode());
        target.setName(source.getName());
        target.setType(source.getType());
        target.setTenantCode(source.getTenantCode());
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}