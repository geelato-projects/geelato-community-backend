package cn.geelato.event.api;

import java.util.List;

public record EventTrace(String rootTraceId, String parentExecutionId, int depth, List<String> visited) {
    public EventTrace {
        if (depth < 0) {
            throw new IllegalArgumentException("事件深度不能为负数");
        }
        visited = List.copyOf(visited);
    }
}
