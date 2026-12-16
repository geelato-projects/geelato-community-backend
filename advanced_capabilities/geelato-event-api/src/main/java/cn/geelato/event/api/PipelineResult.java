package cn.geelato.event.api;

import java.util.List;

public record PipelineResult(String executionId, PipelineOutcome outcome, List<StepResult> steps) {
    public PipelineResult { steps = List.copyOf(steps); }

    public enum PipelineOutcome { SUCCESS, PARTIAL_SUCCESS, FAILED }

    public record StepResult(String taskCode, EventTaskResult result) {}
}
