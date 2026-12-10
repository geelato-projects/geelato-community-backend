package cn.geelato.core.mql.execute;

import lombok.Getter;
import lombok.Setter;

/**
 * @author geemeta
 *
 */
@Getter
@Setter
public class BoundPageSql{
    private BoundSql boundSql;
    private String countSql;
    /** @summary 小计 SQL（GROUP BY），无 summarySpec 时为 null */
    private BoundSql summarySql;
    /** @summary 合计 SQL（无 GROUP BY），withTotal=false 时为 null */
    private BoundSql summaryTotalSql;
}
