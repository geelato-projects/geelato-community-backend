package cn.geelato.mqltest.sql;

import cn.geelato.core.sql.provider.CustomFunctionRewrites;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * gfn_* 自定义函数方言改写注册表单元测试：
 * 已知内置函数（increment/findinset）按方言与上下文改写；未知函数保留存储函数路径。
 */
@DisplayName("gfn_* 函数方言改写注册表")
class CustomFunctionRewritesTest {

    private static final CustomFunctionRewrites.Context[] ALL_CONTEXTS = {
            CustomFunctionRewrites.Context.CONDITION,
            CustomFunctionRewrites.Context.SELECT,
            CustomFunctionRewrites.Context.SET
    };

    @Test
    @DisplayName("gfn_increment：四方言全上下文改写为 (a + b)")
    void incrementRewritesAllDialectsAllContexts() {
        for (String dbType : new String[]{"mysql", "postgresql", "sqlserver", "oracle"}) {
            for (CustomFunctionRewrites.Context ctx : ALL_CONTEXTS) {
                String result = CustomFunctionRewrites.rewrite(dbType, "gfn_increment(login_count,1)", ctx);
                assertEquals("(login_count + 1)", result,
                        dbType + "/" + ctx + " 应改写为算术表达式");
            }
        }
    }

    @Test
    @DisplayName("gfn_findinset：仅 CONDITION 上下文改写")
    void findinsetRewritesOnlyConditionContext() {
        assertEquals("position((',' || 'vip' || ',') in (',' || tags || ','))",
                CustomFunctionRewrites.rewrite("postgresql", "gfn_findinset('vip',tags)",
                        CustomFunctionRewrites.Context.CONDITION));
        assertEquals("CHARINDEX(CONCAT(',', 'vip', ','), CONCAT(',', tags, ','))",
                CustomFunctionRewrites.rewrite("sqlserver", "gfn_findinset('vip',tags)",
                        CustomFunctionRewrites.Context.CONDITION));
        assertEquals("INSTR(',' || tags || ',', ',' || 'vip' || ',')",
                CustomFunctionRewrites.rewrite("oracle", "gfn_findinset('vip',tags)",
                        CustomFunctionRewrites.Context.CONDITION));
        // mysql 保留 geelato.gfn_findinset 存储函数路径（存量行为零变化）
        assertNull(CustomFunctionRewrites.rewrite("mysql", "gfn_findinset('vip',tags)",
                CustomFunctionRewrites.Context.CONDITION));
        // SELECT/SET 上下文不改写
        assertNull(CustomFunctionRewrites.rewrite("postgresql", "gfn_findinset('vip',tags)",
                CustomFunctionRewrites.Context.SELECT));
        assertNull(CustomFunctionRewrites.rewrite("postgresql", "gfn_findinset('vip',tags)",
                CustomFunctionRewrites.Context.SET));
    }

    @Test
    @DisplayName("未注册函数 / 参数含引号逗号解析：不改写或正确切分")
    void unknownFunctionAndQuotedParams() {
        assertNull(CustomFunctionRewrites.rewrite("postgresql", "gfn_unknown(a,b)",
                CustomFunctionRewrites.Context.CONDITION));
        assertNull(CustomFunctionRewrites.rewrite("postgresql", "gfn_increment(a,b)",
                null));
        // 单引号字符串内的逗号不切分
        String result = CustomFunctionRewrites.rewrite("postgresql", "gfn_increment('a,b',1)",
                CustomFunctionRewrites.Context.SET);
        assertEquals("('a,b' + 1)", result);
    }

    @Test
    @DisplayName("非 gfn_ 形态输入返回 null")
    void malformedExpressionReturnsNull() {
        assertNull(CustomFunctionRewrites.rewrite("postgresql", "no_parens", CustomFunctionRewrites.Context.CONDITION));
        assertNull(CustomFunctionRewrites.rewrite(null, "gfn_increment(a,1)", CustomFunctionRewrites.Context.CONDITION));
    }

    // ==================== 裸 SQL 文本级改写（rewriteSqlText） ====================

    @Test
    @DisplayName("文本扫描：find_in_set 词边界命中并按方言改写，其余文本原样保留")
    void textScanRewritesFindInSet() {
        // postgresql/risingwave 文本级：布尔形态 + 消费 > 0 后缀
        String result = CustomFunctionRewrites.rewriteSqlText("postgresql",
                "creator='u1' AND find_in_set('o1', org_ids) > 0", CustomFunctionRewrites.Context.CONDITION);
        assertEquals("creator='u1' AND CAST('o1' AS VARCHAR) = ANY(string_to_array(org_ids, ','))", result);
    }

    @Test
    @DisplayName("文本扫描：大写 FIND_IN_SET 与函数名后空白均可命中")
    void textScanCaseInsensitive() {
        String result = CustomFunctionRewrites.rewriteSqlText("sqlserver",
                "FIND_IN_SET ('u1', creator) > 0", CustomFunctionRewrites.Context.CONDITION);
        assertEquals("CHARINDEX(CONCAT(',', 'u1', ','), CONCAT(',', creator, ',')) > 0", result);
    }

    @Test
    @DisplayName("文本扫描：嵌套括号参数（顶层逗号切分不破坏内层函数）")
    void textScanNestedParenArgs() {
        String result = CustomFunctionRewrites.rewriteSqlText("oracle",
                "find_in_set(trim(x), creator) > 0", CustomFunctionRewrites.Context.CONDITION);
        assertEquals("INSTR(',' || creator || ',', ',' || trim(x) || ',') > 0", result);
    }

    @Test
    @DisplayName("文本扫描：同名标识符（非函数调用）不改写")
    void textScanSkipsIdentifierLikeOccurrence() {
        String result = CustomFunctionRewrites.rewriteSqlText("postgresql",
                "my_find_in_set_col = 'x'", CustomFunctionRewrites.Context.CONDITION);
        assertEquals("my_find_in_set_col = 'x'", result);
    }

    @Test
    @DisplayName("文本扫描：SELECT 上下文不命中 findinset（仅 CONDITION 改写），increment 全上下文改写")
    void textScanContextGating() {
        String where = "find_in_set('u1', creator) > 0 AND increment(age,1) > 10";
        String conditionResult = CustomFunctionRewrites.rewriteSqlText("postgresql", where,
                CustomFunctionRewrites.Context.CONDITION);
        assertTrue(conditionResult.contains("CAST('u1' AS VARCHAR) = ANY(string_to_array(creator, ','))"),
                conditionResult);
        assertTrue(conditionResult.contains("(age + 1)"), conditionResult);
        // SELECT/SET 上下文：find_in_set 保留原样，increment 仍改写
        String selectResult = CustomFunctionRewrites.rewriteSqlText("postgresql", where,
                CustomFunctionRewrites.Context.SELECT);
        assertTrue(selectResult.contains("find_in_set('u1', creator)"), selectResult);
        assertTrue(selectResult.contains("(age + 1)"), selectResult);
    }

    @Test
    @DisplayName("精确元素匹配：needle '1' 不得命中 '10,20,30'（逗号分隔元素级匹配防子串误配）")
    void exactElementMatchNotSubstring() {
        // 场景：related_people_id='10,20,30'，查询 userId=1。
        // FIND_IN_SET('1','10,20,30')=0；pg 布尔形态 '1' = ANY(string_to_array(...)) 逐元素等值，
        // '1' ≠ '10' 同样不命中。若误用裸 POSITION('1' IN ...) 会命中 '10' 内的子串，造成数据越权。
        String pg = CustomFunctionRewrites.rewriteSqlText("postgresql", "find_in_set('1', related_people_id) > 0",
                CustomFunctionRewrites.Context.CONDITION);
        assertEquals("CAST('1' AS VARCHAR) = ANY(string_to_array(related_people_id, ','))", pg);
        String ss = CustomFunctionRewrites.rewriteSqlText("sqlserver", "find_in_set('1', related_people_id) > 0",
                CustomFunctionRewrites.Context.CONDITION);
        assertEquals("CHARINDEX(CONCAT(',', '1', ','), CONCAT(',', related_people_id, ',')) > 0", ss);
        String ora = CustomFunctionRewrites.rewriteSqlText("oracle", "find_in_set('1', related_people_id) > 0",
                CustomFunctionRewrites.Context.CONDITION);
        assertEquals("INSTR(',' || related_people_id || ',', ',' || '1' || ',') > 0", ora);
        // 表达式级入口（MQL gfn_findinset 函数名，外层比较由操作符渲染）保留数值位置形态
        String gfn = CustomFunctionRewrites.rewrite("postgresql", "gfn_findinset('1', related_people_id)",
                CustomFunctionRewrites.Context.CONDITION);
        assertEquals("position((',' || '1' || ',') in (',' || related_people_id || ','))", gfn);
    }

    @Test
    @DisplayName("文本扫描：布尔形态的后缀语义映射（未命中取反、无后缀、不可表达回退）")
    void textScanBooleanSuffixSemantics() {
        // = 0 / < 1 / <= 0 → NOT(布尔形态)；<> 0 / != 0 ⇔ 位置≠0 ⇔ 命中 → 命中形态
        assertEquals("NOT (CAST('u1' AS VARCHAR) = ANY(string_to_array(creator, ',')))",
                CustomFunctionRewrites.rewriteSqlText("postgresql", "find_in_set('u1', creator) = 0",
                        CustomFunctionRewrites.Context.CONDITION));
        assertEquals("CAST('u1' AS VARCHAR) = ANY(string_to_array(creator, ','))",
                CustomFunctionRewrites.rewriteSqlText("postgresql", "find_in_set('u1', creator) <> 0",
                        CustomFunctionRewrites.Context.CONDITION));
        assertEquals("NOT (CAST('u1' AS VARCHAR) = ANY(string_to_array(creator, ',')))",
                CustomFunctionRewrites.rewriteSqlText("postgresql", "find_in_set('u1', creator) < 1",
                        CustomFunctionRewrites.Context.CONDITION));
        // = 1 → 命中形态
        assertEquals("CAST('u1' AS VARCHAR) = ANY(string_to_array(creator, ','))",
                CustomFunctionRewrites.rewriteSqlText("postgresql", "find_in_set('u1', creator) = 1",
                        CustomFunctionRewrites.Context.CONDITION));
        // 无后缀：直接布尔形态（WHERE 谓词）
        assertEquals("CAST('u1' AS VARCHAR) = ANY(string_to_array(creator, ','))",
                CustomFunctionRewrites.rewriteSqlText("postgresql", "find_in_set('u1', creator)",
                        CustomFunctionRewrites.Context.CONDITION));
        // 涉及具体位置值（> 2）无法用布尔表达 → 回退 position 数值形态，后缀保留
        String fallback = CustomFunctionRewrites.rewriteSqlText("postgresql", "find_in_set('u1', creator) > 2",
                CustomFunctionRewrites.Context.CONDITION);
        assertEquals("position((',' || 'u1' || ',') in (',' || creator || ',')) > 2", fallback);
    }

    @Test
    @DisplayName("文本扫描：无注册函数命中或 mysql 方言时原样返回")
    void textScanNoHitReturnsOriginal() {
        String text = "creator='u1' AND status = 1";
        assertEquals(text, CustomFunctionRewrites.rewriteSqlText("postgresql", text,
                CustomFunctionRewrites.Context.CONDITION));
        String fisText = "find_in_set('u1', creator) > 0";
        assertEquals(fisText, CustomFunctionRewrites.rewriteSqlText("mysql", fisText,
                CustomFunctionRewrites.Context.CONDITION));
    }
}
