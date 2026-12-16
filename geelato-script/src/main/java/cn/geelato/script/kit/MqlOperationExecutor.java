package cn.geelato.script.kit;

/**
 * 可选宿主 MQL 完整操作执行器。未注入时保留 SDK 原路径。
 * 实现须保持 Kit 返回结构，覆盖解析前身份、权限、完整命令树及事务边界；
 * 必须尊重 context 的写开关与 dry-run，不把仅保存根记录当作父子操作成功。
 * 返回普通 Java JSON 值，guest 转换仍由 Kit 完成。explain 不经过此接口。
 */
@FunctionalInterface
public interface MqlOperationExecutor {
    Object execute(Request request, KitContext context);

    enum Operation { LIST, MULTI_LIST, SAVE, BATCH_SAVE, MULTI_SAVE, DELETE, DELETE_BY_GQL }

    record Request(Operation operation, String mql, String entityName, String id) {
        public Request {
            java.util.Objects.requireNonNull(operation, "operation");
        }
    }
}
