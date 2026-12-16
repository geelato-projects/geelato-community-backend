package cn.geelato.event.api;

import java.util.Map;

/** summary 只携带操作摘要，不携带完整查询结果。 */
public record EventPayload(String operation, String entityName, Map<String, Object> params,
                           Map<String, Object> summary) {
    public EventPayload {
        params = JsonValue.object(params);
        summary = JsonValue.object(summary);
    }
}
