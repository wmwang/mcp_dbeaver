# db-mcp-server

自建的 JDBC MCP Server(取代 DBeaver Team Edition 的 MCP 功能),支援 DB2 與 Oracle,
針對超大型 schema(半導體 MES)設計 —— 以 metadata「搜尋」取代「列舉」。

**僅限 test 區使用。** 連線帳號請一律使用 DB 唯讀帳號。

📖 [使用者手冊](docs/USER_GUIDE.md)(給查資料的同事)｜[開發者手冊](docs/DEVELOPER_GUIDE.md)(給維護擴充的工程師)

## 技術棧

- Spring Boot 4.1.0 / Java 21
- Spring AI 2.0.0(MCP Java SDK 1.0.x,Streamable HTTP transport)
- HikariCP 多連線池、JSqlParser SQL 白名單

## Tools(10 個)+ Resources(1 個)

| Tool | 說明 |
|---|---|
| `list_connections` | 列出設定的連線 |
| `search_metadata` | **關鍵字搜尋表名/欄位名/註解** —— 大 DB 的入口,取代列舉 |
| `list_tables` | 列指定 schema 的表(支援 pattern) |
| `get_table_details` | 欄位、PK、索引、FK |
| `sample_table` | 抽樣看資料 |
| `profile_column` | 欄位值分佈(抽樣 5 萬筆、DB 端聚合;高基數欄位自動拒絕) |
| `get_glossary` | **業務語意字典**(`glossary.yml`,團隊維護):狀態碼意義、欄位業務含義、join 關係 |
| `execute_sql` | 唯讀查詢:僅單一 SELECT/WITH + row limit + 30s timeout |
| `execute_dml` | 寫入(INSERT/UPDATE/DELETE):限 `allow-dml: true` 的連線,執行前 **Elicitation 使用者反向確認**,標 `destructiveHint` |
| `explain_plan` | 執行計畫(查大表前先確認有走索引) |

Resource:`db://connections` — 連線清單(JSON),client 可直接掛進 context。

## 啟動

```bash
# 1. 改 src/main/resources/application.yml 的連線 url(CHANGE_ME)
# 2. 帳密走環境變數
export MES_DB2_USER=... MES_DB2_PASS=... ORA_USER=... ORA_PASS=...
mvn spring-boot:run
```

MCP endpoint:`http://<host>:8080/mcp`(Streamable HTTP)。

Claude Code 掛載:

```bash
claude mcp add --transport http mes-db http://<host>:8080/mcp
```

## 防護設計

1. **DB 唯讀帳號**(最硬的一層,請 DBA 開)
2. `execute_sql` 經 JSqlParser 解析,僅放行單一 `SELECT`/`WITH`,擋 `FOR UPDATE`
   與 DB2 的 `FINAL/NEW/OLD TABLE (INSERT...)` 寫入型 SELECT
3. 所有查詢 `setMaxRows`(預設 100、硬上限 1000)+ `queryTimeout` 30s
   —— 在 JDBC statement 層**強制**生效,與 agent 的 SQL 寫法無關
3a. `profile_column` 先查抽樣內相異值數,超過 1000 視為高基數欄位(識別碼類)直接拒絕
4. schema/table/column 識別字經 regex 驗證,防拼接注入
5. 所有 tool call 寫 AUDIT log(連線、SQL、耗時)

## 已知事項

- **DB2 `explain_plan`** 需要目標 DB 先建 EXPLAIN tables:
  `CALL SYSPROC.SYSINSTALLOBJECTS('EXPLAIN','C',CAST(NULL AS VARCHAR(128)),CURRENT SCHEMA)`
- **Oracle `explain_plan`** 需寫入 PLAN_TABLE,若該連線 `read-only: true` 會失敗;
  可將該連線改 `read-only: false`,安全性靠 DB 唯讀帳號把關。
- 之後要開放 test 區 DML,只需放寬 `SqlGuard`(白名單加 INSERT/UPDATE),架構不用動。

## 語意字典維護(`glossary.yml`)

DB 只有「結構 + 資料」,代碼的「意義」(如 `LOT_STS` 的 `W1`=Hold)通常在應用程式的 enum 裡。
`glossary.yml` 就是補這塊的接口:團隊隨時往裡面加條目,**改完即生效**(每次查詢重讀,不用重啟)。
agent 查不到條目時會主動提醒使用者把推斷出的結論補進字典,字典會越用越完整。

## 後續擴充(規劃中)

- MES 領域地圖掛成 MCP Resources(WIP/Lot/設備域的核心表與 join 路徑)
- 常用查詢參數化 tool(如 `get_lot_history(lot_id)`)—— 等上線後看 AUDIT log 決定
