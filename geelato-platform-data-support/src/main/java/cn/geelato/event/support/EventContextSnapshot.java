package cn.geelato.event.support;

import cn.geelato.datasource.DynamicDataSourceHolder;
import cn.geelato.security.App;
import cn.geelato.security.SecurityContext;
import cn.geelato.security.Tenant;
import cn.geelato.security.User;
import org.slf4j.MDC;

import java.util.Map;

/**
 * 业务线程上下文快照：身份（用户/租户/应用/口令）、逻辑数据源路由键与 MDC。
 * 只保存受信任标识与线程上下文值，不包含数据库连接串或线程对象。
 */
public final class EventContextSnapshot {

    private final User user;
    private final Tenant tenant;
    private final App app;
    private final String password;
    private final String dataSourceKey;
    private final Map<String, String> mdc;

    private EventContextSnapshot(User user, Tenant tenant, App app, String password,
                                 String dataSourceKey, Map<String, String> mdc) {
        this.user = user;
        this.tenant = tenant;
        this.app = app;
        this.password = password;
        this.dataSourceKey = dataSourceKey;
        this.mdc = mdc == null ? Map.of() : Map.copyOf(mdc);
    }

    /** 在调用线程捕获当前上下文（业务提交线程或已恢复身份的任务线程）。 */
    public static EventContextSnapshot captureCurrent() {
        return new EventContextSnapshot(
                SecurityContext.getCurrentUser(),
                SecurityContext.getCurrentTenant(),
                SecurityContext.getCurrentApp(),
                SecurityContext.getCurrentPassword(),
                DynamicDataSourceHolder.getDataSourceKey(),
                MDC.getCopyOfContextMap());
    }

    /** 由已解析校验的受信任主体显式构造（Worker/异步执行入口）；不读取当前线程身份。 */
    public static EventContextSnapshot of(User user, Tenant tenant, App app,
                                          String dataSourceKey, Map<String, String> mdc) {
        return new EventContextSnapshot(user, tenant, app, null, dataSourceKey, mdc);
    }

    public User user() {
        return user;
    }

    public Tenant tenant() {
        return tenant;
    }

    public App app() {
        return app;
    }

    public String password() {
        return password;
    }

    public String dataSourceKey() {
        return dataSourceKey;
    }

    public Map<String, String> mdc() {
        return mdc;
    }
}