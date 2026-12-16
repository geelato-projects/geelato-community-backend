package cn.geelato.event.support;

import cn.geelato.event.api.ExecutionIdentitySnapshot;

/**
 * 主体/租户一致性校验 SPI：任务执行前核对解析出的主体与信封身份一致。
 * 校验失败必须抛异常阻止执行；客户端不能通过伪造信封设置系统身份。
 */
public interface TrustedPrincipalValidator {

    void validate(ExecutionIdentitySnapshot identity, TrustedIdentityResolver.ResolvedIdentity resolved);

    /** 缺省校验：用户与租户标识必须与信封一致；runAsSystem 不放宽一致性要求。 */
    TrustedPrincipalValidator STRICT = (identity, resolved) -> {
        if (!identity.userId().equals(resolved.user().getUserId())) {
            throw new IllegalStateException("事件身份与解析主体不一致：userId=" + identity.userId());
        }
        String resolvedTenant = resolved.user().getTenantCode();
        if (resolvedTenant != null && !identity.tenantCode().equals(resolvedTenant)) {
            throw new IllegalStateException("事件租户与主体租户不一致：tenantCode=" + identity.tenantCode());
        }
        if (resolved.tenant() != null && !identity.tenantCode().equals(resolved.tenant().getCode())) {
            throw new IllegalStateException("事件租户与解析租户不一致：tenantCode=" + identity.tenantCode());
        }
    };
}