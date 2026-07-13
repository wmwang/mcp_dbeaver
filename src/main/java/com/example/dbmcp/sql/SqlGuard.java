package com.example.dbmcp.sql;

import java.util.regex.Pattern;

import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.update.Update;

/**
 * execute_sql 的防線：只放行單一 SELECT / WITH 查詢。
 * 環境是 test 區 + DB 唯讀帳號，這裡是第二層保險，同時避免 agent 誤下慢查詢。
 */
public final class SqlGuard {

    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z][A-Za-z0-9_$#]*$");

    /** DB2 可用 SELECT 語法做寫入：SELECT ... FROM FINAL|NEW|OLD TABLE (INSERT/UPDATE/DELETE ...) */
    private static final Pattern DB2_DATA_CHANGE_REF = Pattern.compile("(?i)\\b(FINAL|NEW|OLD)\\s+TABLE\\s*\\(");

    private SqlGuard() {
    }

    public static void assertReadOnly(String sql) {
        Statement stmt;
        try {
            stmt = CCJSqlParserUtil.parse(sql);
        } catch (Exception e) {
            throw new IllegalArgumentException("SQL 無法解析（僅允許單一 SELECT / WITH 查詢）: " + e.getMessage());
        }
        if (!(stmt instanceof Select)) {
            throw new IllegalArgumentException(
                    "只允許 SELECT / WITH 查詢，收到: " + stmt.getClass().getSimpleName());
        }
        if (sql.toUpperCase().contains("FOR UPDATE")) {
            throw new IllegalArgumentException("不允許 FOR UPDATE");
        }
        if (DB2_DATA_CHANGE_REF.matcher(sql).find()) {
            throw new IllegalArgumentException("不允許 data-change table reference（FINAL/NEW/OLD TABLE）");
        }
    }

    /** execute_dml 解析結果：語句類型 + 目標表，供 Elicitation 確認訊息使用 */
    public record DmlInfo(String type, String table) {
    }

    /** execute_dml 的防線：只放行單一 INSERT / UPDATE / DELETE，回傳解析摘要 */
    public static DmlInfo assertDml(String sql) {
        Statement stmt;
        try {
            stmt = CCJSqlParserUtil.parse(sql);
        } catch (Exception e) {
            throw new IllegalArgumentException("SQL 無法解析（僅允許單一 INSERT / UPDATE / DELETE）: " + e.getMessage());
        }
        return switch (stmt) {
            case Insert ins -> new DmlInfo("INSERT", ins.getTable().getFullyQualifiedName());
            case Update upd -> new DmlInfo("UPDATE", upd.getTable().getFullyQualifiedName());
            case Delete del -> new DmlInfo("DELETE", del.getTable().getFullyQualifiedName());
            default -> throw new IllegalArgumentException(
                    "只允許 INSERT / UPDATE / DELETE，收到: " + stmt.getClass().getSimpleName()
                            + "（查詢請改用 execute_sql）");
        };
    }

    /** schema / table / column 這類會拼進 SQL 的識別字，擋掉注入 */
    public static String safeIdentifier(String name, String what) {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("不合法的" + what + ": " + name);
        }
        return name;
    }
}
