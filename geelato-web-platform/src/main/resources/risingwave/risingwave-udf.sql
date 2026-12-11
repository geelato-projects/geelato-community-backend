-- RisingWave 内嵌 Python UDF：geelato.gfn_fuzzymatch
--
-- 与 MySQL 存储函数 geelato.gfn_fuzzymatch(field_val, search_str) 语义严格对齐：
--   1. field_val 或 search_str 为 NULL/空串时返回 0；
--   2. 清洗 search_str：全角逗号→英文逗号；单遍合并连续两个逗号（REPLACE(',,',',') 非重叠语义）；
--      仅 TRIM 首尾空格（词内空格为字面量）；清洗后为空返回 0；
--   3. 仅转义 \ 与 .（先 \ 后 .），逗号转 | 构成"任一关键词命中即命中"的 OR 正则；
--   4. 命中返回 1，不命中返回 0（多关键词 OR、正则元字符按原样求值）。
-- 依赖：RisingWave v1.8+（内嵌 Python UDF）。
-- ⚠️ 内嵌 Python UDF 默认关闭，需在 risingwave.toml 中开启并重启生效（否则报
-- "python UDF is not enabled in configuration"）：
--   [udf]
--   enable_embedded_python_udf = true
-- Docker 部署：挂载自定义 toml 并以 --config-path 指定。
-- 逐行调用开销高于内建正则，生产建议开启 [experiment:search] 走 regexp_count
-- 内建改写路径（本 UDF 作为兜底与非 gt:0 形态的支撑）。
-- 部署：在 RisingWave 上以管理员连接执行本脚本（幂等）。
CREATE SCHEMA IF NOT EXISTS geelato;

DROP FUNCTION IF EXISTS geelato.gfn_fuzzymatch(varchar, varchar);

CREATE FUNCTION geelato.gfn_fuzzymatch(field_val varchar, search_str varchar)
RETURNS int
LANGUAGE python AS $$

def gfn_fuzzymatch(field_val, search_str):
    if field_val is None or search_str is None:
        return 0
    if field_val == '' or search_str == '':
        return 0
    s = search_str.replace('\uff0c', ',')
    s = s.replace(',,', ',')
    s = s.strip(' ')
    if s == '':
        return 0
    p = s.replace('\\', '\\\\').replace('.', '\\.').replace(',', '|')
    import re
    return 1 if re.search(p, field_val) else 0

$$;

-- 执行权限（必须）：RisingWave 函数默认仅所有者可执行，且 GRANT 不支持 TO PUBLIC——
-- 取消下行注释，将 <rw_user> 替换为平台连接 RisingWave 的用户名（报错特征：
-- Permission denied: permission denied for function "gfn_fuzzymatch": "EXECUTE"）。
-- 也可批量授权：GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA geelato TO <rw_user>;
-- GRANT EXECUTE ON FUNCTION geelato.gfn_fuzzymatch(varchar, varchar) TO <rw_user>;
