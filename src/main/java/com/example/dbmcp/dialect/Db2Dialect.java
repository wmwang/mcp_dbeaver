package com.example.dbmcp.dialect;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

public class Db2Dialect implements Dialect {

    @Override
    public String name() {
        return "DB2";
    }

    @Override
    public String searchMetadataSql(int limit) {
        return """
                SELECT c.TABSCHEMA AS TABLE_SCHEMA, c.TABNAME AS TABLE_NAME, c.COLNAME AS COLUMN_NAME,
                       c.TYPENAME AS DATA_TYPE, c.REMARKS AS COLUMN_COMMENT, t.REMARKS AS TABLE_COMMENT
                FROM SYSCAT.COLUMNS c
                JOIN SYSCAT.TABLES t ON t.TABSCHEMA = c.TABSCHEMA AND t.TABNAME = c.TABNAME
                WHERE t.TYPE IN ('T', 'V')
                  AND t.TABSCHEMA NOT LIKE 'SYS%%'
                  AND (UPPER(c.TABNAME) LIKE ? OR UPPER(c.COLNAME) LIKE ?
                       OR UPPER(COALESCE(c.REMARKS, '')) LIKE ? OR UPPER(COALESCE(t.REMARKS, '')) LIKE ?)
                ORDER BY c.TABSCHEMA, c.TABNAME, c.COLNO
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
            return jdbc.queryForList("""
                    SELECT o.OPERATOR_ID, o.OPERATOR_TYPE, o.TOTAL_COST
                    FROM EXPLAIN_OPERATOR o
                    WHERE o.EXPLAIN_TIME = (SELECT MAX(EXPLAIN_TIME) FROM EXPLAIN_OPERATOR)
                    ORDER BY o.OPERATOR_ID
                    """);
        } catch (Exception e) {
            return List.of(Map.of(
                    "error", e.getMessage(),
                    "hint", "DB2 需要先建立 EXPLAIN tables：CALL SYSPROC.SYSINSTALLOBJECTS('EXPLAIN','C',CAST(NULL AS VARCHAR(128)),CURRENT SCHEMA)"));
        }
    }
}
