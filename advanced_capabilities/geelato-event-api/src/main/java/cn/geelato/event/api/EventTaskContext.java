package cn.geelato.event.api;

import java.util.Map;
import java.util.Objects;

public record EventTaskContext(EventEnvelope envelope, EventTaskDefinition task,
                               Map<String, Object> params, Map<String, Object> steps,
                               String sideEffectKey) {
    public EventTaskContext {
        Objects.requireNonNull(envelope, "envelope");
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(sideEffectKey, "sideEffectKey");
        params = JsonValue.object(params);
        steps = JsonValue.object(steps);
    }
}
