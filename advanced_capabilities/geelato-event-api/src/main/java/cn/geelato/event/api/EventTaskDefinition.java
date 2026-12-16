package cn.geelato.event.api;

import java.util.Map;
import java.util.Objects;

public record EventTaskDefinition(String taskCode, int seq, String type, Map<String, Object> config,
                                  StepPolicy policy) {
    public EventTaskDefinition {
        Objects.requireNonNull(taskCode, "taskCode");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(policy, "policy");
        config = JsonValue.object(config);
    }

    public enum FailurePolicy { STOP, CONTINUE }

    /** maxAttempts 包含首次；是否支持重试由引擎能力决定。 */
    public record StepPolicy(FailurePolicy onFailure, int maxAttempts, long timeoutMs,
                             long retryInitialMs, long retryMaxMs) {
        public StepPolicy {
            Objects.requireNonNull(onFailure, "onFailure");
            if (maxAttempts < 1 || timeoutMs < 1 || retryInitialMs < 1 || retryMaxMs < retryInitialMs) {
                throw new IllegalArgumentException("非法步骤策略");
            }
        }
    }
}
