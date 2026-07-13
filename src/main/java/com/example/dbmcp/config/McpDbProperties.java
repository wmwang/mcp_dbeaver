package com.example.dbmcp.config;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "mcp-db")
public class McpDbProperties {

    /** execute_sql / sample 類查詢的硬性逾時（秒） */
    private int queryTimeoutSeconds = 30;

    /** agent 未指定時的預設回傳筆數上限 */
    private int defaultMaxRows = 100;

    /** 單次查詢可要求的筆數上限（防止 agent 傳一個超大 maxRows） */
    private int hardMaxRows = 1000;

    /** 業務語意字典檔路徑（YAML，團隊手動維護） */
    private String glossaryPath = "glossary.yml";

    private Map<String, ConnectionDef> connections = new LinkedHashMap<>();

    public enum DialectType { DB2, ORACLE }

    public static class ConnectionDef {
        private String url;
        private String username;
        private String password;
        private DialectType dialect;
        private String description = "";
        private boolean readOnly = true;

        /** 是否開放 execute_dml（INSERT/UPDATE/DELETE）。開啟時該連線應設 read-only: false 並使用具寫入權限的帳號 */
        private boolean allowDml = false;

        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public DialectType getDialect() { return dialect; }
        public void setDialect(DialectType dialect) { this.dialect = dialect; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isReadOnly() { return readOnly; }
        public void setReadOnly(boolean readOnly) { this.readOnly = readOnly; }
        public boolean isAllowDml() { return allowDml; }
        public void setAllowDml(boolean allowDml) { this.allowDml = allowDml; }
    }

    public int getQueryTimeoutSeconds() { return queryTimeoutSeconds; }
    public void setQueryTimeoutSeconds(int queryTimeoutSeconds) { this.queryTimeoutSeconds = queryTimeoutSeconds; }
    public int getDefaultMaxRows() { return defaultMaxRows; }
    public void setDefaultMaxRows(int defaultMaxRows) { this.defaultMaxRows = defaultMaxRows; }
    public int getHardMaxRows() { return hardMaxRows; }
    public void setHardMaxRows(int hardMaxRows) { this.hardMaxRows = hardMaxRows; }
    public String getGlossaryPath() { return glossaryPath; }
    public void setGlossaryPath(String glossaryPath) { this.glossaryPath = glossaryPath; }
    public Map<String, ConnectionDef> getConnections() { return connections; }
    public void setConnections(Map<String, ConnectionDef> connections) { this.connections = connections; }
}
