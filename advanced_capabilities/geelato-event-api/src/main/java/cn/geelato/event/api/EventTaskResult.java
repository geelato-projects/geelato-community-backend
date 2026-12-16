package cn.geelato.event.api;

import java.util.Objects;

public record EventTaskResult(TaskOutcome outcome, Object output, String errorCode, String errorMessage) {
    public EventTaskResult {
        Objects.requireNonNull(outcome, "outcome");
        output = JsonValue.freeze(output);
    }

    public enum TaskOutcome { SUCCESS, RETRYABLE_FAIL, PERMANENT_FAIL }
}
