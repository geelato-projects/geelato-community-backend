package cn.geelato.event.support.data;

import cn.geelato.security.User;
import cn.geelato.security.UserOrg;
import cn.geelato.security.UserOrgInfoEnricher;
import cn.geelato.security.UserOrgRole;
import cn.geelato.security.UserRole;
import cn.geelato.security.UserSnapshot;
import cn.geelato.security.UserSnapshotLoader;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台用户快照加载器（企业共享数据适配）：SQL 与主服务 DBUserSnapshotLoader 完全一致，
 * 保证 Worker 与主服务的用户/角色/组织视图同源。不带组件 stereotype，由宿主显式装配。
 */
public class PlatformUserSnapshotLoader implements UserSnapshotLoader {

    private final JdbcTemplate platformJdbcTemplate;

    public PlatformUserSnapshotLoader(JdbcTemplate platformJdbcTemplate) {
        this.platformJdbcTemplate = platformJdbcTemplate;
    }

    @Override
    public UserSnapshot load(UserOrgInfoEnricher userOrgInfoEnricher) {
        Map<String, User> userById = new LinkedHashMap<>();
        Map<String, Map<String, User>> extendIndex = new LinkedHashMap<>();

        List<User> users = platformJdbcTemplate.query(
                "select id, login_name, name, tenant_code, weixin_unionId, weixin_work_userId from platform_user where del_status = 0",
                (rs, rowNum) -> {
                    User u = new User();
                    u.setUserId(rs.getString("id"));
                    u.setLoginName(rs.getString("login_name"));
                    u.setUserName(rs.getString("name"));
                    u.setTenantCode(rs.getString("tenant_code"));
                    u.setWeixinUnionId(rs.getString("weixin_unionId"));
                    u.setWeixinWorkUserId(rs.getString("weixin_work_userId"));
                    return u;
                }
        );
        for (User user : users) {
            putUser(userById, extendIndex, user);
        }
        List<Map<String, Object>> roleMapList = platformJdbcTemplate.queryForList(
                "select ru.user_id, r.id, r.code, r.name, r.type, r.tenant_code " +
                        "from platform_role r join platform_role_r_user ru on r.id = ru.role_id and ru.del_status = 0 " +
                        "where r.del_status = 0"
        );
        for (Map<String, Object> rm : roleMapList) {
            String userId = String.valueOf(rm.get("user_id"));
            User user = userById.get(userId);
            if (user == null) {
                continue;
            }
            List<UserRole> list = user.getUserRoles();
            if (list == null) {
                list = new ArrayList<>();
                user.setUserRoles(list);
            }
            UserRole ur = new UserRole();
            ur.setId(String.valueOf(rm.get("id")));
            ur.setCode(getMapString(rm, "code"));
            ur.setName(String.valueOf(rm.get("name")));
            ur.setType(getMapString(rm, "type"));
            ur.setTenantCode(getMapString(rm, "tenant_code"));
            list.add(ur);
        }
        List<Map<String, Object>> orgRoleMapList = platformJdbcTemplate.queryForList(
                "select uor.user_id, uor.org_id, r.id, r.code, r.name, r.type, r.tenant_code " +
                        "from platform_user_r_org_role uor join platform_role r on r.id = uor.role_id " +
                        "where uor.del_status = 0 and r.del_status = 0"
        );
        for (Map<String, Object> orm : orgRoleMapList) {
            String userId = String.valueOf(orm.get("user_id"));
            User user = userById.get(userId);
            if (user == null) {
                continue;
            }
            List<UserOrgRole> orgRoles = user.getUserOrgRoles();
            if (orgRoles == null) {
                orgRoles = new ArrayList<>();
                user.setUserOrgRoles(orgRoles);
            }
            UserOrgRole uor = new UserOrgRole();
            uor.setId(String.valueOf(orm.get("id")));
            uor.setCode(getMapString(orm, "code"));
            uor.setName(String.valueOf(orm.get("name")));
            uor.setType(getMapString(orm, "type"));
            uor.setTenantCode(getMapString(orm, "tenant_code"));
            uor.setOrgId(String.valueOf(orm.get("org_id")));
            orgRoles.add(uor);
        }
        List<Map<String, Object>> orgMapList = platformJdbcTemplate.queryForList(
                "select user_id, org_id, org_name, default_org from platform_org_r_user where del_status = 0"
        );
        for (Map<String, Object> om : orgMapList) {
            String userId = String.valueOf(om.get("user_id"));
            User user = userById.get(userId);
            if (user == null) {
                continue;
            }
            List<UserOrg> orgs = user.getUserOrgs();
            if (orgs == null) {
                orgs = new ArrayList<>();
                user.setUserOrgs(orgs);
            }
            UserOrg uo = new UserOrg();
            String orgId = String.valueOf(om.get("org_id"));
            uo.setOrgId(orgId);
            uo.setName(String.valueOf(om.get("org_name")));
            Object defaultOrg = om.get("default_org");
            boolean isDefaultOrg = "1".equals(String.valueOf(defaultOrg)) || Boolean.TRUE.equals(defaultOrg);
            uo.setDefaultOrg(isDefaultOrg);
            userOrgInfoEnricher.enrich(uo);
            orgs.add(uo);
            if (isDefaultOrg && orgId != null && !orgId.isEmpty()) {
                user.setOrgId(orgId);
                user.setDefaultOrgId(orgId);
            }
        }
        for (User user : userById.values()) {
            userOrgInfoEnricher.enrich(user);
            if (user.getUserRoles() == null) {
                user.setUserRoles(Collections.emptyList());
            } else {
                user.setUserRoles(List.copyOf(user.getUserRoles()));
            }
            if (user.getUserOrgs() == null) {
                user.setUserOrgs(Collections.emptyList());
            } else {
                user.setUserOrgs(List.copyOf(user.getUserOrgs()));
            }
            if (user.getUserOrgRoles() == null) {
                user.setUserOrgRoles(Collections.emptyList());
            } else {
                user.setUserOrgRoles(List.copyOf(user.getUserOrgRoles()));
            }
        }
        return UserSnapshot.from(userById, extendIndex);
    }

    private String getMapString(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v == null ? null : v.toString();
    }

    private void putUser(Map<String, User> userById, Map<String, Map<String, User>> extendIndex, User user) {
        if (user == null || user.getUserId() == null || user.getUserId().isEmpty()) {
            return;
        }
        userById.put(user.getUserId(), user);
        putExtend(extendIndex, "loginName", user.getLoginName(), user);
        putExtend(extendIndex, "weixinUnionId", user.getWeixinUnionId(), user);
        putExtend(extendIndex, "weixinWorkUserId", user.getWeixinWorkUserId(), user);
    }

    private void putExtend(Map<String, Map<String, User>> extendIndex, String type, String key, User user) {
        if (key == null || key.isEmpty()) {
            return;
        }
        extendIndex.computeIfAbsent(type, k -> new LinkedHashMap<>()).put(key, user);
    }
}