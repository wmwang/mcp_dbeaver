# db-mcp-server 開發者手冊

> 對象:要維護、擴充這個 MCP server 的工程師。
> 讀完應該能:加一條連線、加一個 tool、支援一種新資料庫、理解每一層防護的理由。

---

## 1. 技術棧與版本

| 元件 | 版本 | 備註 |
|---|---|---|
| Java | 21 | Spring Boot 4 最低要求 |
| Spring Boot | 4.1.0 | |
| Spring AI | 2.0.0 | 內含 MCP Java SDK 1.0.x(官方 SDK,Anthropic 與 Spring 團隊共同維護) |
| MCP transport | Streamable HTTP | 現行規格標準;SSE 已 deprecated |
| HikariCP | 隨 Boot | 每條 DB 連線一個獨立 pool |
| JSqlParser | 5.3 | SQL 白名單解析 |
| DB2 driver | com.ibm.db2:jcc 12.1.5.0 | |
| Oracle driver | com.oracle.database.jdbc:ojdbc17 23.26.2.0.0 | OTN 免費授權可商用 |

## 2. 架構總覽

```
MCP client (Claude Code 等)
    │  Streamable HTTP  POST /mcp
    ▼
Spring AI MCP Server(auto-config,annotation scanner)
    │  依 JSON schema 驗證參數後分派
    ▼
DbTools / GlossaryTools(@McpTool 方法)
    │
    ├─ SqlGuard         ── SQL 白名單、識別字驗證
    ├─ ConnectionRegistry ─ connectionId → HikariDataSource + Dialect
    │       └─ Dialect(Db2Dialect / OracleDialect)── 方言 SQL
    ▼
JdbcTemplate(setMaxRows + queryTimeout 強制生效)──▶ DB2 / Oracle(test 區,唯讀帳號)
```

### 專案結構

```
src/main/java/com/example/dbmcp/
├── DbMcpApplication.java        # 進入點;排除 DataSourceAutoConfiguration(見 §7 坑 1)
├── config/
│   ├── McpDbProperties.java     # mcp-db.* 設定(連線、上限、glossary 路徑)
│   └── ConnectionRegistry.java  # 多連線池管理;jdbc() 出廠即帶 maxRows/timeout
├── dialect/
│   ├── Dialect.java             # 介面;共通 SQL 放 default method
│   ├── Db2Dialect.java          # SYSCAT 搜尋、EXPLAIN tables
│   └── OracleDialect.java       # ALL_* 搜尋、DBMS_XPLAN
├── sql/
│   └── SqlGuard.java            # SELECT-only 白名單、識別字 regex
└── tools/
    ├── DbTools.java             # 8 個 DB tool
    └── GlossaryTools.java       # get_glossary(讀 glossary.yml)
glossary.yml                     # 業務語意字典(團隊維護,每次查詢即時重讀)
```

## 3. 設定(`application.yml`)

```yaml
mcp-db:
  query-timeout-seconds: 30   # JDBC statement 層強制逾時
  default-max-rows: 100       # agent 未指定時的筆數
  hard-max-rows: 1000         # agent 要再多也就到這
  glossary-path: glossary.yml # 語意字典路徑(可放絕對路徑)
  connections:
    <connectionId>:
      url: jdbc:db2://host:50000/DB   # 或 jdbc:oracle:thin:@//host:1521/SVC
      username: ${ENV_VAR:}           # 帳密一律走環境變數,不落檔
      password: ${ENV_VAR:}
      dialect: DB2                    # DB2 | ORACLE
      description: 給 agent 看的說明   # 會出現在 list_connections
      read-only: true                 # Hikari connection read-only hint
```

**新增一條連線 = 加一段 yaml,不用改任何程式。**
注意:Oracle 連線若要用 `explain_plan`,該連線需 `read-only: false`
(EXPLAIN PLAN 要寫 PLAN_TABLE),安全性靠 DB 端唯讀帳號把關。

## 4. 如何加一個 tool

1. 在 `DbTools`(或新開一個 `@Component`)加方法:

```java
@McpTool(name = "get_lot_history", description = "查詢指定 lot 的完整過站歷程。")
public List<Map<String, Object>> getLotHistory(
        @McpToolParam(description = "連線 ID", required = true) String connectionId,
        @McpToolParam(description = "Lot ID", required = true) String lotId,
        @McpToolParam(description = "最多幾筆（預設 100）", required = false) Integer limit) {
    ...
}
```

2. 規則:
   - **選填參數必須標 `required = false`**,預設是必填(見 §7 坑 2)
   - description 寫給 agent 看:什麼時候該用、什麼時候不該用、有什麼限制——
     這是 prompt 的一部分,寫得好壞直接影響 agent 行為
   - 回傳值直接回 Java 物件(List/Map/record),框架自動轉 JSON
   - 進 DB 的查詢一律經 `registry.jdbc(connectionId, maxRows)` 出廠(自帶防護)
   - 會拼進 SQL 的識別字一律過 `SqlGuard.safeIdentifier()`
   - 呼叫 `audit()` 留審計紀錄

3. 重啟即生效,annotation scanner 會自動註冊(啟動 log 找 `Registered tools: N` 確認)。

## 5. 如何支援新資料庫(如 SQL Server)

1. `McpDbProperties.DialectType` 加列舉值
2. 實作 `Dialect` 介面(必要:`searchMetadataSql` 查該 DB 的 catalog view、`explain`;
   `sampleSql`/`profileSql`/`distinctCountSql` 若該 DB 支援 `FETCH FIRST` 可沿用 default)
3. `ConnectionRegistry` 建構子的 switch 加一個 case
4. pom.xml 加 driver

## 6. 防護層設計(改動前先讀這節)

分層原則:**DB 端唯讀帳號是唯一可完全信任的防線,server 端全部是第二層**。

| 層 | 實作 | 擋什麼 |
|---|---|---|
| 1. DB 唯讀帳號 | DBA 開的帳號只有 SELECT 權限 | 一切寫入,包含 server 端漏掉的 |
| 2. SQL 白名單 | `SqlGuard`:JSqlParser 解析,僅 `Select` 類放行 | DML/DDL、多語句(parse 會失敗)、`FOR UPDATE`、DB2 `FINAL/NEW/OLD TABLE(INSERT...)` 寫入型 SELECT |
| 3. 識別字驗證 | `safeIdentifier()` regex `^[A-Za-z][A-Za-z0-9_$#]*$` | schema/table/column 參數的 SQL 注入 |
| 4. 資源上限 | `setMaxRows`(≤1000)+ `setQueryTimeout`(30s),JDBC statement 層 | 巨量回傳撐爆 agent context、慢查詢佔死 DB |
| 5. 高基數保護 | `profile_column` 先查抽樣內相異值數,>1000 拒絕 | 對識別碼欄位做無意義的 GROUP BY |
| 6. 審計 | `AUDIT` logger:conn、tool、SQL、耗時 | 事後追查 |
| 7. DML 三重關卡 | `execute_dml`:連線層 `allow-dml` 白名單 → JSqlParser 僅放行單一 INSERT/UPDATE/DELETE → **Elicitation 使用者反向確認**(拒絕即中止並留審計) | 未經人工確認的寫入 |

改 `SqlGuard` 時注意:**不要用字串 startsWith("SELECT") 之類的判斷取代 parser**;
之後若要開放 test 區 DML,是把白名單放寬(允許 `Insert`/`Update` 類),不是拆掉這層。

## 7. 踩過的坑(2026-07 建置時)

1. **Spring Boot 4 autoconfigure 拆包**:`DataSourceAutoConfiguration` 從
   `org.springframework.boot.autoconfigure.jdbc` 搬到 `org.springframework.boot.jdbc.autoconfigure`。
   本專案自管多連線池,必須在 `@SpringBootApplication(exclude=...)` 排除它,否則啟動要求 `spring.datasource`。
2. **`@McpToolParam` 預設必填**:沒標 `required = false` 的參數會進 JSON schema 的 required,
   client 沒傳直接被擋在參數驗證(錯誤訊息:`未找到所需屬性`)。
3. **search.maven.org 索引過時**:查依賴版本以 `repo1.maven.org/maven2/.../maven-metadata.xml` 為準。
4. **Hikari `initializationFailTimeout(-1)`**:必設。否則任何一條 DB 連不上,整個 server 起不來;
   設了之後連線問題延後到第一次真正使用該連線時才報。
5. **Spring Boot 4 用 Jackson 3**:`ObjectMapper` 的套件是 `tools.jackson.databind`,
   不是 Jackson 2 的 `com.fasterxml.jackson.databind`,照舊寫會編譯失敗。
6. **Elicitation 需要 client 支援**:tool 方法多收一個 `McpSyncServerExchange` 參數
   (Spring AI 自動注入,不會出現在 tool 的參數 schema 裡),呼叫 `createElicitation()`;
   不支援 elicitation 的 client 打 `execute_dml` 會失敗,`execute_sql` 等唯讀工具不受影響。

## 8. 建置、執行、煙霧測試

```bash
mvn compile                 # 編譯
mvn spring-boot:run         # 本機執行(先 export 帳密環境變數)
mvn package                 # 打 fat jar → target/db-mcp-server-0.1.0-SNAPSHOT.jar
```

不接真實 DB 的協定煙霧測試(server 起著時):

```bash
H='Content-Type: application/json'; A='Accept: application/json, text/event-stream'
# 1. initialize,取 session id
SID=$(curl -s -D - -o /dev/null -X POST http://localhost:8080/mcp -H "$H" -H "$A" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke","version":"0"}}}' \
  | grep -i mcp-session-id | tr -d '\r' | awk '{print $2}')
# 2. 列工具(應有 9 個)
curl -s -X POST http://localhost:8080/mcp -H "$H" -H "$A" -H "mcp-session-id: $SID" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
# 3. 防線測試:DELETE 應被拒絕
curl -s -X POST http://localhost:8080/mcp -H "$H" -H "$A" -H "mcp-session-id: $SID" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"execute_sql","arguments":{"connectionId":"mes-db2","sql":"DELETE FROM X.Y"}}}'
```

## 9. 部署備忘(test 區)

- fat jar + JRE 21 即可跑;容器化的話 base image 用 `eclipse-temurin:21-jre`
- 帳密走環境變數或 secret 管理,**不要**寫進 application.yml 提交
- 目前 endpoint 無認證——test 區內網可接受,若要跨網段開放,
  最低成本方案是前面掛 reverse proxy 加 token;MCP 規格原生支援 OAuth2,之後可循 Spring Security 整合
- `glossary.yml` 建議放共用路徑或納入 git,讓團隊都能提交條目

## 10. Roadmap

- [ ] 接真實 test DB 驗證 `search_metadata` 效能(SYSCAT/ALL_* 大 schema join 若慢,加 Caffeine 快取)
- [ ] MES 領域地圖掛成 MCP Resources(WIP/Lot/設備域核心表與 join 路徑)
- [ ] 依 AUDIT log 統計高頻查詢,包成參數化 tool(如 `get_lot_history`)
- [ ] 認證(reverse proxy token → OAuth2)
- [ ] 對 2026-07-28 新版 MCP 規格的升級評估(跟著 Spring AI / MCP Java SDK 版本走即可)
