package cn.geelato.event.support;

import cn.geelato.event.api.ExecutionIdentitySnapshot;
import cn.geelato.security.App;
import cn.geelato.security.Tenant;
import cn.geelato.security.User;

/**
 * 受信任身份解析 SPI：把信封中的逻辑身份标识解析为平台主体对象。
 * 实现方必须校验主体真实存在且与快照一致；找不到时抛异常，不创建占位身份。
 * runAsSystem 只能由受权管理配置决定，解析实现不得依据 MQL 参数提升权限。
 */
public interface TrustedIdentityResolver {

    ResolvedIdentity resolve(ExecutionIdentitySnapshot identity);

    /** 解析结果：平台主体对象；tenant/app 允许为平台缺省值，user 不允许为 null。 */
    record ResolvedIdentity(User user, Tenant tenant, App app) {
        public ResolvedIdentity {
            if (user == null) {
                throw new IllegalArgumentException("受信任身份解析结果缺少用户主体");
            }
        }
    }
}