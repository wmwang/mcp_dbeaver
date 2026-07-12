package com.example.dbmcp.dialect;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * DB2 / Oracle 唯二需要分開寫的地方：catalog view 的 metadata 搜尋、執行計畫。
 * 其餘（row limit、抽樣）兩邊語法相同，放 default method。
 */
public interface Dialect {

    String name();

    /** 以關鍵字搜尋表名 / 欄位名 / 註解，回傳欄位固定為
     *  TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME, DATA_TYPE, COLUMN_COMMENT, TABLE_COMMENT */
    String searchMetadataSql(int limit);

    /** searchMetadataSql 對應的 bind 參數 */
    Object[] searchMetadataParams(String keyword);

    List<Map<String, Object>> explain(JdbcTemplate jdbc, String sql);

    /** DB2 與 Oracle 12c+ 都支援 FETCH FIRST n ROWS ONLY */
    default String sampleSql(String schema, String table, int rows) {
        return "SELECT * FROM %s.%s FETCH FIRST %d ROWS ONLY".formatted(schema, table, rows);
    }

    /** 抽樣範圍內的相異值數量，profile_column 用來擋高基數欄位（如 LOT_ID） */
    default String distinctCountSql(String schema, String table, String column, int sampleRows) {
        return "SELECT COUNT(DISTINCT %s) AS DC FROM (SELECT %s FROM %s.%s FETCH FIRST %d ROWS ONLY) s"
                .formatted(column, column, schema, table, sampleRows);
    }

    /** 欄位值分佈：先抽樣 sampleRows 筆再 GROUP BY，避免對 MES 大表全表掃描 */
    default String profileSql(String schema, String table, String column, int topN, int sampleRows) {
        return """
                SELECT %s AS COL_VALUE, COUNT(*) AS CNT
                FROM (SELECT %s FROM %s.%s FETCH FIRST %d ROWS ONLY) s
                GROUP BY %s
                ORDER BY CNT DESC
                FETCH FIRST %d ROWS ONLY
                """.formatted(column, column, schema, table, sampleRows, column, topN);
    }
}
