package cn.geelato.event.api;

import java.util.Objects;

/** 准入回执不是任务终态；UNKNOWN 禁止自动重投或降级。 */
public record SubmissionReceipt(String executionId, String engineId, Acceptance acceptance,
                                String backendExecutionId, String reasonCode) {
    public SubmissionReceipt {
        Objects.requireNonNull(executionId, "executionId");
        Objects.requireNonNull(engineId, "engineId");
        Objects.requireNonNull(acceptance, "acceptance");
    }

    public enum Acceptance { ACCEPTED_VOLATILE, ACCEPTED_DURABLE, REJECTED, UNKNOWN }
}
