package com.example.dbmcp.tools;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.dbmcp.config.ConnectionRegistry;
import com.example.dbmcp.config.McpDbProperties;
import com.example.dbmcp.sql.SqlGuard;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DbTools {

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");

    /** 抽樣 5 萬筆中相異值超過此數即視為高基數欄位，拒絕 profile */
    private static final long HIGH_CARDINALITY_THRESHOLD = 1000;

    private final ConnectionRegistry registry;
    private final McpDbProperties props;

    public DbTools(ConnectionRegistry registry, McpDbProperties props) {
        this.registry = registry;
        this.props = props;
    }

    @McpTool(name = "list_connections", description = "列出所有已設定的資料庫連線（connectionId、DB 類型、說明）。其他工具都需要 connectionId 參數。")
    public List<Map<String, Object>> listConnections() {
        List<Map<String, Object>> out = new ArrayList<>();
        registry.definitions().forEach((id, def) -> out.add(Map.of(
                "connectionId", id,
                "dialect", def.getDialect().name(),
                "description", def.getDescription(),
                "readOnly", def.isReadOnly(),
                "allowDml", def.isAllowDml())));
        return out;
    }

    @McpTool(name = "search_metadata", description = """
            以關鍵字搜尋表名、欄位名、表/欄位註解（大小寫不敏感、部分比對）。
            資料庫規模非常大（半導體 MES，數千張表），請優先用這個工具找目標表，不要列舉全部表名。""")
    public List<Map<String, Object>> searchMetadata(
            @McpToolParam(description = "連線 ID（見 list_connections）", required = true) String connectionId,
            @McpToolParam(description = "關鍵字，例如 LOT、HOLD、EQP", required = true) String keyword,
            @McpToolParam(description = "最多回傳幾筆（預設 50，上限 200）", required = false) Integer limit) {
        int n = clamp(limit, 50, 200);
        var dialect = registry.dialect(connectionId);
        long t0 = System.currentTimeMillis();
        List<Map<String, Object>> rows = registry.jdbc(connectionId, n)
                .queryForList(dialect.searchMetadataSql(n), dialect.searchMetadataParams(keyword));
        audit(connectionId, "search_metadata", keyword, t0);
        return rows;
    }

    @McpTool(name = "list_tables", description = "列出指定 schema 下的表（可加名稱 pattern，%為萬用字元）。大 schema 請務必給 pattern。")
    public List<Map<String, Object>> listTables(
            @McpToolParam(description = "連線 ID", required = true) String connectionId,
            @McpToolParam(description = "schema 名稱", required = true) String schema,
            @McpToolParam(description = "表名 pattern，例如 WIP%（預設 %）", required = false) String namePattern,
            @McpToolParam(description = "最多回傳幾筆（預設 100，上限 500）", required = false) Integer limit) throws Exception {
        int n = clamp(limit, 100, 500);
        String pattern = (namePattern == null || namePattern.isBlank()) ? "%" : namePattern;
        List<Map<String, Object>> out = new ArrayList<>();
        long t0 = System.currentTimeMillis();
        try (Connection con = registry.dataSource(connectionId).getConnection();
             ResultSet rs = con.getMetaData().getTables(null, schema.toUpperCase(), pattern.toUpperCase(),
                     new String[] { "TABLE", "VIEW" })) {
            while (rs.next() && out.size() < n) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("schema", rs.getString("TABLE_SCHEM"));
                row.put("name", rs.getString("TABLE_NAME"));
                row.put("type", rs.getString("TABLE_TYPE"));
                row.put("remarks", rs.getString("REMARKS"));
                out.add(row);
            }
        }
        audit(connectionId, "list_tables", schema + "/" + pattern, t0);
        return out;
    }

    @McpTool(name = "get_table_details", description = "取得單一表的完整結構：欄位（型別、nullable、註解）、主鍵、索引、外鍵。")
    public Map<String, Object> getTableDetails(
            @McpToolParam(description = "連線 ID", required = true) String connectionId,
            @McpToolParam(description = "schema 名稱", required = true) String schema,
            @McpToolParam(description = "表名", required = true) String table) throws Exception {
        String sch = SqlGuard.safeIdentifier(schema, "schema").toUpperCase();
        String tab = SqlGuard.safeIdentifier(table, "表名").toUpperCase();
        Map<String, Object> out = new LinkedHashMap<>();
        long t0 = System.currentTimeMillis();
        try (Connection con = registry.dataSource(connectionId).getConnection()) {
            DatabaseMetaData md = con.getMetaData();

            List<Map<String, Object>> columns = new ArrayList<>();
            try (ResultSet rs = md.getColumns(null, sch, tab, "%")) {
                while (rs.next()) {
                    Map<String, Object> col = new LinkedHashMap<>();
                    col.put("name", rs.getString("COLUMN_NAME"));
                    col.put("type", rs.getString("TYPE_NAME"));
                    col.put("size", rs.getInt("COLUMN_SIZE"));
                    col.put("nullable", rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable);
                    col.put("remarks", rs.getString("REMARKS"));
                    columns.add(col);
                }
            }

            List<String> pk = new ArrayList<>();
            try (ResultSet rs = md.getPrimaryKeys(null, sch, tab)) {
                while (rs.next()) {
                    pk.add(rs.getString("COLUMN_NAME"));
                }
            }

            List<Map<String, Object>> indexes = new ArrayList<>();
            try (ResultSet rs = md.getIndexInfo(null, sch, tab, false, true)) {
                while (rs.next()) {
                    if (rs.getString("INDEX_NAME") == null) {
                        continue;
                    }
                    Map<String, Object> ix = new LinkedHashMap<>();
                    ix.put("name", rs.getString("INDEX_NAME"));
                    ix.put("column", rs.getString("COLUMN_NAME"));
                    ix.put("unique", !rs.getBoolean("NON_UNIQUE"));
                    indexes.add(ix);
                }
            }

            List<Map<String, Object>> fks = new ArrayList<>();
            try (ResultSet rs = md.getImportedKeys(null, sch, tab)) {
                while (rs.next()) {
                    Map<String, Object> fk = new LinkedHashMap<>();
                    fk.put("column", rs.getString("FKCOLUMN_NAME"));
                    fk.put("refSchema", rs.getString("PKTABLE_SCHEM"));
                    fk.put("refTable", rs.getString("PKTABLE_NAME"));
                    fk.put("refColumn", rs.getString("PKCOLUMN_NAME"));
                    fks.add(fk);
                }
            }

            out.put("schema", sch);
            out.put("table", tab);
            out.put("columns", columns);
            out.put("primaryKey", pk);
            out.put("indexes", indexes);
            out.put("foreignKeys", fks);
        }
        audit(connectionId, "get_table_details", sch + "." + tab, t0);
        return out;
    }

    @McpTool(name = "sample_table", description = "抽樣看幾筆實際資料，快速了解表內容長什麼樣子。")
    public List<Map<String, Object>> sampleTable(
            @McpToolParam(description = "連線 ID", required = true) String connectionId,
            @McpToolParam(description = "schema 名稱", required = true) String schema,
            @McpToolParam(description = "表名", required = true) String table,
            @McpToolParam(description = "筆數（預設 10，上限 50）", required = false) Integer rows) {
        int n = clamp(rows, 10, 50);
        String sql = registry.dialect(connectionId).sampleSql(
                SqlGuard.safeIdentifier(schema, "schema"), SqlGuard.safeIdentifier(table, "表名"), n);
        long t0 = System.currentTimeMillis();
        List<Map<String, Object>> out = registry.jdbc(connectionId, n).queryForList(sql);
        audit(connectionId, "sample_table", sql, t0);
        return out;
    }

    @McpTool(name = "profile_column", description = """
            看某欄位的值分佈（抽樣前 5 萬筆，回傳出現次數最多的值）。
            MES 有大量代碼欄位（如狀態碼），用這個工具推斷代碼的實際意義。""")
    public List<Map<String, Object>> profileColumn(
            @McpToolParam(description = "連線 ID", required = true) String connectionId,
            @McpToolParam(description = "schema 名稱", required = true) String schema,
            @McpToolParam(description = "表名", required = true) String table,
            @McpToolParam(description = "欄位名", required = true) String column,
            @McpToolParam(description = "回傳前幾名（預設 20，上限 100）", required = false) Integer topN) {
        int n = clamp(topN, 20, 100);
        String sch = SqlGuard.safeIdentifier(schema, "schema");
        String tab = SqlGuard.safeIdentifier(table, "表名");
        String col = SqlGuard.safeIdentifier(column, "欄位名");
        var dialect = registry.dialect(connectionId);
        long t0 = System.currentTimeMillis();

        // 高基數欄位（如 LOT_ID）做值分佈沒有意義又傷 DB，先擋下
        Long distinct = registry.jdbc(connectionId, 1)
                .queryForObject(dialect.distinctCountSql(sch, tab, col, 50_000), Long.class);
        if (distinct != null && distinct > HIGH_CARDINALITY_THRESHOLD) {
            audit(connectionId, "profile_column(rejected:high-cardinality)", sch + "." + tab + "." + col, t0);
            return List.of(Map.of(
                    "highCardinality", true,
                    "distinctInSample", distinct,
                    "hint", "此欄位在抽樣 5 萬筆中有 " + distinct + " 個相異值，屬於高基數欄位（識別碼類），"
                            + "值分佈分析不適用。代碼類欄位（狀態碼、類別碼）才適合 profile_column。"));
        }

        String sql = dialect.profileSql(sch, tab, col, n, 50_000);
        List<Map<String, Object>> out = registry.jdbc(connectionId, n).queryForList(sql);
        audit(connectionId, "profile_column", sql, t0);
        return out;
    }

    @McpTool(name = "execute_sql", description = """
            執行唯讀 SQL 查詢（僅允許單一 SELECT / WITH）。
            結果有筆數上限與逾時限制；查大表前建議先用 explain_plan 確認不會全表掃描。""")
    public Map<String, Object> executeSql(
            @McpToolParam(description = "連線 ID", required = true) String connectionId,
            @McpToolParam(description = "SQL（僅 SELECT / WITH）", required = true) String sql,
            @McpToolParam(description = "最多回傳幾筆（預設 100）", required = false) Integer maxRows) {
        SqlGuard.assertReadOnly(sql);
        int n = clamp(maxRows, props.getDefaultMaxRows(), props.getHardMaxRows());
        JdbcTemplate jdbc = registry.jdbc(connectionId, n);
        long t0 = System.currentTimeMillis();
        List<Map<String, Object>> rows = jdbc.queryForList(sql);
        long ms = System.currentTimeMillis() - t0;
        audit(connectionId, "execute_sql", sql, t0);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rowCount", rows.size());
        out.put("truncated", rows.size() >= n);
        out.put("elapsedMs", ms);
        out.put("rows", rows);
        return out;
    }

    @McpTool(name = "execute_dml",
            description = """
                    執行單一 INSERT / UPDATE / DELETE（限 allow-dml: true 的連線）。
                    執行前會經過使用者反向確認（Elicitation），使用者拒絕即中止。
                    查詢請一律用 execute_sql，不要用這個工具。""",
            annotations = @McpTool.McpAnnotations(
                    title = "執行寫入 SQL（需使用者確認）",
                    readOnlyHint = false,
                    destructiveHint = true,
                    idempotentHint = false,
                    openWorldHint = false))
    public Map<String, Object> executeDml(
            McpSyncServerExchange exchange,
            @McpToolParam(description = "連線 ID（該連線需 allow-dml: true）", required = true) String connectionId,
            @McpToolParam(description = "單一 INSERT / UPDATE / DELETE 語句", required = true) String sql) {
        var def = registry.definition(connectionId);
        if (def == null) {
            registry.dataSource(connectionId); // 丟出帶可用連線清單的錯誤訊息
        }
        if (!def.isAllowDml()) {
            throw new IllegalArgumentException(
                    "連線 " + connectionId + " 未開放寫入（allow-dml: false），此為設定層白名單，需管理者在 application.yml 開啟");
        }
        if (def.isReadOnly()) {
            throw new IllegalStateException(
                    "連線 " + connectionId + " 標記 read-only: true，無法寫入；開放 DML 的連線請設 read-only: false 並使用具寫入權限的帳號");
        }
        SqlGuard.DmlInfo info = SqlGuard.assertDml(sql);

        long t0 = System.currentTimeMillis();
        McpSchema.ElicitResult confirm = exchange.createElicitation(McpSchema.ElicitRequest.builder()
                .message("""
                        ⚠️ AI 即將對資料庫執行寫入操作，請人工確認：

                        連線：%s（%s）
                        操作：%s
                        目標表：%s
                        SQL：
                        %s
                        """.formatted(connectionId, def.getDescription(), info.type(), info.table(), sql))
                .requestedSchema(Map.of(
                        "type", "object",
                        "properties", Map.of("confirm", Map.of(
                                "type", "boolean",
                                "description", "確認執行此 " + info.type() + "？")),
                        "required", List.of("confirm")))
                .build());

        boolean accepted = confirm.action() == McpSchema.ElicitResult.Action.ACCEPT
                && confirm.content() != null
                && Boolean.TRUE.equals(confirm.content().get("confirm"));
        if (!accepted) {
            audit(connectionId, "execute_dml(rejected:" + confirm.action() + ")", sql, t0);
            return Map.of("executed", false,
                    "reason", "使用者未確認（" + confirm.action() + "），操作已中止。請勿擅自重試，先與使用者討論。");
        }

        int affected = registry.jdbc(connectionId, 0).update(sql);
        audit(connectionId, "execute_dml(confirmed)", sql, t0);
        return Map.of("executed", true, "type", info.type(), "table", info.table(), "affectedRows", affected);
    }

    @McpTool(name = "explain_plan", description = "查看 SQL 的執行計畫與成本，不實際執行。查詢 MES 大表前先用這個確認有走索引。")
    public List<Map<String, Object>> explainPlan(
            @McpToolParam(description = "連線 ID", required = true) String connectionId,
            @McpToolParam(description = "要分析的 SELECT SQL", required = true) String sql) {
        SqlGuard.assertReadOnly(sql);
        long t0 = System.currentTimeMillis();
        List<Map<String, Object>> out = registry.dialect(connectionId)
                .explain(registry.jdbc(connectionId, 500), sql);
        audit(connectionId, "explain_plan", sql, t0);
        return out;
    }

    private int clamp(Integer requested, int dflt, int max) {
        int v = (requested == null || requested <= 0) ? dflt : requested;
        return Math.min(v, max);
    }

    private void audit(String connectionId, String tool, String detail, long startMillis) {
        AUDIT.info("conn={} tool={} elapsedMs={} detail={}",
                connectionId, tool, System.currentTimeMillis() - startMillis,
                detail.replaceAll("\\s+", " ").trim());
    }
}
