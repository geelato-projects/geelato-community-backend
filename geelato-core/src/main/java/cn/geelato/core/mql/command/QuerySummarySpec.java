package cn.geelato.core.mql.command;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * @summary 聚合定义：按 groupColumns 分组（支持逗号分隔多字段），metrics 聚合后小计行与合计行混入明细 data。
 * 缺省响应键跟随该字段在 @fs 中的响应键（别名优先，其次字段名），SQL 构建期解析；
 * 多字段时每个分组列在自己的响应键上携带组值，归并按多列复合组值判定边界。
 */
@Getter
@Setter
public class QuerySummarySpec {

    /** 分组字段名（请求原值，可逗号分隔多字段） */
    private String groupBy;
    /** 分组列名（逐字段翻译后的 snake 列名，顺序与请求一致） */
    private List<String> groupColumns = new ArrayList<>();
    private List<SummaryMetric> metrics = new ArrayList<>();
    /** 是否追加合计行（不带 group by 的全量聚合） */
    private boolean withTotal = true;

    /** 缓存签名：聚合定义参与 md5 输入，同一查询不同聚合定义产生不同 key */
    public String signatureString() {
        StringBuilder raw = new StringBuilder();
        raw.append("groupBy=").append(String.join(",", groupColumns)).append('&');
        raw.append("total=").append(withTotal).append('&');
        raw.append("metrics=");
        for (SummaryMetric metric : metrics) {
            raw.append(metric.getFn()).append('(').append(metric.getField()).append(')');
            if (metric.getExplicitAlias() != null) {
                raw.append(' ').append(metric.getExplicitAlias());
            }
            raw.append(',');
        }
        return raw.toString();
    }

    @Getter
    @Setter
    public static class SummaryMetric {
        /** 小写聚合函数名 */
        private String fn;
        /** 字段名（请求原值）；count(*) 时为 "*" */
        private String field;
        /** 显式别名，可空；缺省键由 SQL 构建期按 @fs 响应键解析 */
        private String explicitAlias;
    }
}
