package cn.geelato.core.mql.spi;

/** 可选的保留关键词语法扩展；内置关键词始终由原解析器处理。 */
public interface MqlKeywordExtension {
    boolean supports(String keyword);

    /**
     * 接收原始 JSON 值（不转为字符串），返回非空不可变元信息。
     * 此阶段只解析语法；禁止执行 SQL、启动任务或修改业务 JSON。
     * 功能禁用不应移除语法提供者，运行期是否启用由提供者自行决定。
     */
    Object parse(String keyword, Object rawValue, String operation, String sourcePath);
}
