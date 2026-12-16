package cn.geelato.event.api;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record EventPlanSnapshot(String eventCode, long version, String contentHash,
                                ConcurrencySpec concurrency, int maxDepth,
                                Map<String, Object> defaultParams, List<EventTaskDefinition> steps) {
    public EventPlanSnapshot {
        Objects.requireNonNull(eventCode, "eventCode");
        Objects.requireNonNull(concurrency, "concurrency");
        if (version < 1 || maxDepth < 1) {
            throw new IllegalArgumentException("版本及深度必须为正数");
        }
        defaultParams = JsonValue.object(defaultParams);
        steps = List.copyOf(steps);
    }

    public enum ConcurrencyMode { PARALLEL, KEYED_SERIAL }

    public record ConcurrencySpec(ConcurrencyMode mode, String lockScope, String lockKeyExpr) {
        public ConcurrencySpec {
            Objects.requireNonNull(mode, "mode");
        }
    }
}
