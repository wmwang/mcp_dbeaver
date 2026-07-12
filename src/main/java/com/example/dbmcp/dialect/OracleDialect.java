package com.example.dbmcp.dialect;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

public class OracleDialect implements Dialect {

    @Override
    public String name() {
        return "ORACLE";
    }

    @Override
    public String searchMetadataSql(int limit) {
        return """
                SELECT c.OWNER AS TABLE_SCHEMA, c.TABLE_NAME, c.COLUMN_NAME,
                       c.DATA_TYPE, cc.COMMENTS AS COLUMN_COMMENT, tc.COMMENTS AS TABLE_COMMENT
                FROM ALL_TAB_COLUMNS c
                LEFT JOIN ALL_COL_COMMENTS cc
                       ON cc.OWNER = c.OWNER AND cc.TABLE_NAME = c.TABLE_NAME AND cc.COLUMN_NAME = c.COLUMN_NAME
                LEFT JOIN ALL_TAB_COMMENTS tc
                       ON tc.OWNER = c.OWNER AND tc.TABLE_NAME = c.TABLE_NAME
                WHERE c.OWNER NOT IN ('SYS','SYSTEM','XDB','MDSYS','CTXSYS','ORDSYS','OUTLN','DBSNMP','WMSYS','APPQOSSYS')
                  AND (UPPER(c.TABLE_NAME) LIKE ? OR UPPER(c.COLUMN_NAME) LIKE ?
                       OR UPPER(NVL(cc.COMMENTS, ' ')) LIKE ? OR UPPER(NVL(tc.COMMENTS, ' ')) LIKE ?)
                ORDER BY c.OWNER, c.TABLE_NAME, c.COLUMN_ID
                FETCH FIRST %d ROWS ONLY
                """.formatted(limit);
    }

    @Override
    public Object[] searchMetadataParams(String keyword) {
        String like = "%" + keyword.toUpperCase() + "%";
        return new Object[] { like, like, like, like };
    }

    @Override
    public List<Map<String, Object>> explain(JdbcTemplate jdbc, String sql) {
        try {
            jdbc.execute("EXPLAIN PLAN FOR " + sql);
            return jdbc.queryForList("SELECT PLAN_TABLE_OUTPUT FROM TABLE(DBMS_XPLAN.DISPLAY())");
        } catch (Exception e) {
            return List.of(Map.of(
                    "error", e.getMessage(),
                    "hint", "若連線設定 read-only=true，EXPLAIN PLAN 無法寫入 PLAN_TABLE；此連線可改 read-only=false 並改用 DB 端唯讀帳號"));
        }
    }
}
