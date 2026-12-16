package cn.geelato.event.api;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EventContractTest {
    @Test
    @SuppressWarnings("unchecked")
    void snapshotsDoNotRetainMutableValues() {
        List<Object> items = new ArrayList<>(List.of("before"));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("items", items);
        params.put("nullable", null);
        EventPayload payload = new EventPayload("save", "order", params, Map.of());
        items.add("after");
        params.put("new", true);
        assertEquals(List.of("before"), payload.params().get("items"));
        assertTrue(payload.params().containsKey("nullable"));
        assertFalse(payload.params().containsKey("new"));
        assertThrows(UnsupportedOperationException.class, () -> payload.params().put("x", 1));
        assertThrows(UnsupportedOperationException.class,
                () -> ((List<Object>) payload.params().get("items")).add("x"));
    }

    @Test
    void rejectsCyclesAndNonJsonValues() {
        List<Object> cyclic = new ArrayList<>();
        cyclic.add(cyclic);
        assertThrows(IllegalArgumentException.class, () -> JsonValue.freeze(cyclic));
        assertThrows(IllegalArgumentException.class, () -> JsonValue.freeze(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> JsonValue.freeze(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> JsonValue.freeze(new Object()));
        assertThrows(IllegalArgumentException.class, () -> JsonValue.freeze(Map.of(1, "bad-key")));
    }

    @Test
    void sharedReferencesAreCopiedRatherThanTreatedAsCycles() {
        List<Object> shared = new ArrayList<>(List.of("ok"));
        assertEquals(List.of(List.of("ok"), List.of("ok")), JsonValue.freeze(List.of(shared, shared)));
    }

    @Test
    void policiesRejectInvalidAttemptOrTimeoutBounds() {
        assertThrows(IllegalArgumentException.class, () -> new EventTaskDefinition.StepPolicy(
                EventTaskDefinition.FailurePolicy.STOP, 0, 1000, 100, 1000));
        assertThrows(IllegalArgumentException.class, () -> new EventTaskDefinition.StepPolicy(
                EventTaskDefinition.FailurePolicy.STOP, 1, 0, 100, 1000));
        assertThrows(IllegalArgumentException.class, () -> new EventTaskDefinition.StepPolicy(
                EventTaskDefinition.FailurePolicy.CONTINUE, 1, 1000, 1000, 100));
    }

    @Test
    void envelopeCannotReplaceCapturedPlanVersion() {
        EventPlanSnapshot plan = new EventPlanSnapshot("fee", 1, "hash",
                new EventPlanSnapshot.ConcurrencySpec(EventPlanSnapshot.ConcurrencyMode.PARALLEL, null, null),
                5, Map.of(), List.of());
        assertThrows(IllegalArgumentException.class, () -> new EventEnvelope(1, "id", "test", "native",
                "fee", 2, plan, new EventPayload("save", "order", Map.of(), Map.of()),
                new ExecutionIdentitySnapshot("user", "tenant", "app", "primary", false),
                new EventTrace("trace", null, 0, List.of()), "order-1", "dedup"));
    }
}
