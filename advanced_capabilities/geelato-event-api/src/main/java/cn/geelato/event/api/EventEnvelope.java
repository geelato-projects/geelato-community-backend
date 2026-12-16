package cn.geelato.event.api;

import java.util.Objects;

public record EventEnvelope(int schemaVersion, String executionId, String executionNamespace,
                            String engineId, String eventCode, long planVersion, EventPlanSnapshot plan,
                            EventPayload payload, ExecutionIdentitySnapshot identity, EventTrace trace,
                            String bizKey, String idempotencyKey) {
    public EventEnvelope {
        if (schemaVersion != 1) {
            throw new IllegalArgumentException("不支持的信封版本：" + schemaVersion);
        }
        Objects.requireNonNull(executionId, "executionId");
        Objects.requireNonNull(executionNamespace, "executionNamespace");
        Objects.requireNonNull(engineId, "engineId");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(trace, "trace");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        if (!Objects.equals(eventCode, plan.eventCode()) || planVersion != plan.version()) {
            throw new IllegalArgumentException("信封与计划版本不一致");
        }
    }
}
