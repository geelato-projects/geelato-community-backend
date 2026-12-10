package cn.geelato.web.platform.boot;

import cn.geelato.core.GlobalContext;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * MQL 聚合扩展开关（@summary/@having/@fs 聚合函数），默认关闭；
 * core 层无 Spring 依赖，经 GlobalContext 静态选项下发（沿用 MetaQueryCache 模式）。
 */
@Component
public class MqlAggregateConfiguration {

    @Value("${geelato.mql.aggregate.enabled:false}")
    private boolean enabled;

    @PostConstruct
    void apply() {
        GlobalContext.setMqlAggregateOption(enabled);
    }
}
