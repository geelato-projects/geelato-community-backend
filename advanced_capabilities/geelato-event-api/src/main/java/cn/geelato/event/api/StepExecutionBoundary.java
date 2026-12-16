package cn.geelato.event.api;

import java.util.function.Supplier;

/** 厂商 Journal 与通用业务步骤之间的边界，不暴露 SDK Context。 */
public interface StepExecutionBoundary {
    EventTaskResult executeStep(StepIdentity step, EventTaskDefinition.StepPolicy policy,
                                Supplier<EventTaskResult> action);

    record StepIdentity(String executionId, long planVersion, int seq, String taskCode) {}
}
