package cn.geelato.core.mql.spi.support;

import cn.geelato.core.mql.command.MqlCommandExtension;
import cn.geelato.core.mql.spi.MqlKeywordExtension;
import cn.geelato.core.util.BeansUtils;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.context.ApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** 仅在出现非内置保留关键词时解析提供者；普通 MQL 不做 Bean 查找。 */
public final class MqlKeywordExtensionResolver {
    private static volatile Snapshot cached;

    private record Snapshot(ApplicationContext context, List<MqlKeywordExtension> providers) {}

    private MqlKeywordExtensionResolver() {}

    public static List<MqlCommandExtension> extract(JSONObject node, Predicate<String> builtIn,
                                                     String operation, String path) {
        List<MqlCommandExtension> result = null;
        for (var iterator = node.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            String key = entry.getKey();
            if (!key.startsWith("@") || builtIn.test(key)) {
                continue;
            }
            MqlKeywordExtension selected = null;
            for (MqlKeywordExtension provider : providers()) {
                if (provider.supports(key)) {
                    if (selected != null) {
                        throw new IllegalStateException("保留关键词存在多个扩展提供者：" + key);
                    }
                    selected = provider;
                }
            }
            if (selected == null) {
                throw new IllegalArgumentException("未安装保留关键词扩展：" + key);
            }
            String sourcePath = childPath(path, key);
            Object value = selected.parse(key, entry.getValue(), operation, sourcePath);
            if (result == null) {
                result = new ArrayList<>();
            }
            result.add(new MqlCommandExtension(key, sourcePath, value));
            iterator.remove();
        }
        return result == null ? List.of() : List.copyOf(result);
    }

    /** 使用 JSON Pointer 转义，区分实体名中的分隔符与真正的嵌套路径。 */
    public static String childPath(String path, String segment) {
        return path + "/" + segment.replace("~", "~0").replace("/", "~1");
    }

    private static List<MqlKeywordExtension> providers() {
        ApplicationContext context = BeansUtils.getApplicationContext();
        if (context == null) {
            return List.of();
        }
        Snapshot snapshot = cached;
        if (snapshot != null && snapshot.context == context) {
            return snapshot.providers;
        }
        synchronized (MqlKeywordExtensionResolver.class) {
            snapshot = cached;
            if (snapshot == null || snapshot.context != context) {
                snapshot = new Snapshot(context, List.copyOf(context.getBeansOfType(MqlKeywordExtension.class).values()));
                cached = snapshot;
            }
            return snapshot.providers;
        }
    }
}
