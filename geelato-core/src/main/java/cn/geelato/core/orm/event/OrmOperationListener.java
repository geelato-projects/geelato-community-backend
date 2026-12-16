package cn.geelato.core.orm.event;

import cn.geelato.core.mql.command.BaseCommand;
import cn.geelato.core.mql.command.MqlCommandExtension;

import java.util.List;

/** ORM Event 的可选整次操作观察接口，不拥有业务事务，也不实现任何任务调度。 */
public interface OrmOperationListener {
    boolean supports(Operation operation);

    /** 业务执行前校验/捕获上下文；异常允许阻止本次操作。 */
    Observation prepare(Operation operation);

    record Operation(String kind, List<? extends BaseCommand<?>> commands,
                     List<MqlCommandExtension> extensions) {
        public Operation {
            commands = List.copyOf(commands);
            extensions = List.copyOf(extensions);
        }
    }

    interface Observation {
        /** 在 ORM 已回填成功结果的原执行线程同步调用；观察者应在此复制需要的结果。 */
        default void saved(SaveEventContext context) {}
        default void deleted(DeleteEventContext context) {}
        default void queried(QueryEventContext context, Object result) {}

        /** 整次操作成功，且范围所属事务及所有观察到的写操作均已提交后调用；无事务时等待范围成功结束。 */
        void afterCommit();

        /** 未成功结束、范围所属事务或写操作回滚、观察失败；不能据此宣称无事务写入已被回滚。 */
        default void discarded() {}
    }
}
