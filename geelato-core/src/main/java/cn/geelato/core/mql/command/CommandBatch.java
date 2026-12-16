package cn.geelato.core.mql.command;

import java.util.ArrayList;
import java.util.List;

/** 在保持 List 返回契约的同时携带整次操作的扩展，不把根级声明复制到每一行。 */
public final class CommandBatch<C extends BaseCommand<?>> extends ArrayList<C> {
    private final List<MqlCommandExtension> operationExtensions;

    private CommandBatch(List<C> commands, List<MqlCommandExtension> extensions) {
        super(commands);
        operationExtensions = List.copyOf(extensions);
    }

    public List<MqlCommandExtension> operationExtensions() {
        return operationExtensions;
    }

    public static <C extends BaseCommand<?>> List<C> withExtensions(
            List<C> commands, List<MqlCommandExtension> extensions) {
        return extensions.isEmpty() ? commands : new CommandBatch<>(commands, extensions);
    }
}
