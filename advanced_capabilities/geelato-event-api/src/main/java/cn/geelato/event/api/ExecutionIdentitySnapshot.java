package cn.geelato.event.api;

import java.util.Objects;

/** 仅保存受信任身份标识；不包含登录令牌、数据库连接串或凭据。 */
public record ExecutionIdentitySnapshot(String userId, String tenantCode, String appId,
                                        String dataSourceId, boolean runAsSystem) {
    public ExecutionIdentitySnapshot {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(tenantCode, "tenantCode");
        Objects.requireNonNull(appId, "appId");
        Objects.requireNonNull(dataSourceId, "dataSourceId");
    }
}
