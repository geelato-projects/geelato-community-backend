package cn.geelato.event.api;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;

public interface EventExecutionEngine {
    String getId();
    EngineCapabilities capabilities();
    EnginePreflightResult preflight(EngineRequirements requirements);
    CompletionStage<SubmissionReceipt> submit(EventEnvelope envelope);
    EngineDrainStatus inspectDrain(EngineDrainScope scope);

    record EngineCapabilities(boolean durable, boolean keyedSerial, boolean retry,
                              boolean compensation, Set<String> taskTypes) {
        public EngineCapabilities { taskTypes = Set.copyOf(taskTypes); }
    }

    record EngineRequirements(List<EventPlanSnapshot> plans) {
        public EngineRequirements { plans = List.copyOf(plans); }
    }

    record EnginePreflightResult(boolean ready, List<String> reasons) {
        public EnginePreflightResult { reasons = List.copyOf(reasons); }
    }

    record EngineDrainScope(String executionNamespace) {}

    /** completeView=false 时，不可由零计数推导安全切换。 */
    record EngineDrainStatus(String nodeId, String bootId, String engineId, String executionNamespace,
                             long queued, long active, long unknown, boolean completeView,
                             boolean historyConfirmed, Map<String, Long> remoteStates,
                             List<String> blockers) {
        public EngineDrainStatus {
            remoteStates = Map.copyOf(remoteStates);
            blockers = List.copyOf(blockers);
        }
    }
}
