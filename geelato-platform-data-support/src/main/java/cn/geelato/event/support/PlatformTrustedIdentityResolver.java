package cn.geelato.event.support;

import cn.geelato.event.api.ExecutionIdentitySnapshot;
import cn.geelato.security.App;
import cn.geelato.security.Tenant;
import cn.geelato.security.User;
import cn.geelato.security.UserProvider;

/**
 * 平台受信任身份解析：用户主体必须经 UserProvider 真实存在，不创建占位身份；
 * 租户/应用按信封受信任标识构造逻辑对象。runAsSystem 不在此提升。
 * 位于共享数据适配：主服务与独立 Worker 使用同一解析与校验语义。
 */
public class PlatformTrustedIdentityResolver implements TrustedIdentityResolver {

    private final UserProvider userProvider;

    public PlatformTrustedIdentityResolver(UserProvider userProvider) {
        this.userProvider = userProvider;
    }

    @Override
    public ResolvedIdentity resolve(ExecutionIdentitySnapshot identity) {
        User user = userProvider.getUserById(identity.userId());
        if (user == null) {
            throw new IllegalStateException("事件身份用户不存在：" + identity.userId());
        }
        if (user.getTenantCode() != null && !identity.tenantCode().equals(user.getTenantCode())) {
            throw new IllegalStateException("事件租户与用户所属租户不一致：" + identity.tenantCode());
        }
        Tenant tenant = new Tenant(identity.tenantCode());
        App app = null;
        if (identity.appId() != null && !identity.appId().isEmpty()) {
            app = new App();
            app.setId(identity.appId());
        }
        return new ResolvedIdentity(user, tenant, app);
    }
}