package cn.geelato.event.support;

import cn.geelato.datasource.DynamicDataSourceHolder;
import cn.geelato.event.api.ExecutionIdentitySnapshot;
import cn.geelato.security.App;
import cn.geelato.security.SecurityContext;
import cn.geelato.security.Tenant;
import cn.geelato.security.User;

/**
 * 受信任身份快照工具：只从当前线程的平台上下文采集标识，不接受外部传入的主体提升。
 * 缺少必要身份时抛异常，不创建占位身份。
 */
public final class EventIdentities {

    /** 无显式路由键时的逻辑数据源标识（与平台 primary 缺省一致）。 */
    public static final String DEFAULT_DATA_SOURCE_ID = "primary";

    private EventIdentities() {
    }

    /** 业务提交线程捕获信封身份；用户/租户缺失即拒绝，不做占位。 */
    public static ExecutionIdentitySnapshot captureCurrent() {
        User user = SecurityContext.getCurrentUser();
        Tenant tenant = SecurityContext.getCurrentTenant();
        App app = SecurityContext.getCurrentApp();
        if (user == null || user.getUserId() == null) {
            throw new IllegalStateException("事件触发缺少受信任用户身份");
        }
        String tenantCode = tenant != null ? tenant.getCode() : user.getTenantCode();
        if (tenantCode == null || tenantCode.isBlank()) {
            throw new IllegalStateException("事件触发缺少受信任租户身份");
        }
        String dataSourceKey = DynamicDataSourceHolder.getDataSourceKey();
        return new ExecutionIdentitySnapshot(
                user.getUserId(),
                tenantCode,
                app != null && app.getId() != null ? app.getId() : "",
                dataSourceKey == null || dataSourceKey.isBlank() ? DEFAULT_DATA_SOURCE_ID : dataSourceKey,
                SecurityContext.isSystemPrincipal());
    }

    /** 由已解析校验的主体构造任务线程上下文快照（Worker/异步执行入口）。 */
    public static EventContextSnapshot contextOf(TrustedIdentityResolver.ResolvedIdentity resolved,
                                                 String dataSourceId) {
        String key = dataSourceId == null || dataSourceId.isBlank() ? DEFAULT_DATA_SOURCE_ID : dataSourceId;
        return EventContextSnapshot.of(resolved.user(), resolved.tenant(), resolved.app(), key, null);
    }
}