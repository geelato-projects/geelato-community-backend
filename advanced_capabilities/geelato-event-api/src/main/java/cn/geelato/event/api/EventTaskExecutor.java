package cn.geelato.event.api;

import java.util.List;

public interface EventTaskExecutor {
    String getType();
    ValidationResult validateConfig(EventTaskDefinition definition);
    EventTaskResult execute(EventTaskContext context);

    record ValidationResult(List<String> errors) {
        public ValidationResult { errors = List.copyOf(errors); }
        public boolean valid() { return errors.isEmpty(); }
    }
}
