# db-mcp-server 使用者手冊

> 對象:要透過 AI agent(Claude Code 等)查詢 test 區 DB2 / Oracle 資料庫的同事。
> 你不需要懂 MCP 或寫程式,掛上之後用中文問問題就好。

---

## 1. 這是什麼

db-mcp-server 讓 AI agent 能直接查詢公司 test 區的資料庫(MES DB2、Oracle)。
掛上之後,你可以直接問 agent:

- 「lot hold 的紀錄存在哪張表?」
- 「幫我查 LOT123456 最近的過站紀錄」
- 「EQP_STS 這個欄位的 E1 是什麼意思?」

agent 會自己呼叫工具去搜表、看結構、查資料,你不用寫 SQL(會寫更好,可以直接叫它執行)。

**安全性**:整個服務只連 test 區、使用 DB 唯讀帳號、只允許 SELECT 查詢,
單次查詢筆數與時間都有上限,所有查詢都有留審計紀錄。你不會弄壞任何東西。

## 2. 開始使用

### 2.1 前置需求

- 安裝好 Claude Code(或其他支援 MCP Streamable HTTP 的 client)
- 取得 server 位址(找維運同事要,格式如 `http://<host>:8080/mcp`)

### 2.2 掛載(Claude Code)

```bash
claude mcp add --transport http mes-db http://<host>:8080/mcp
```

掛好後啟動 Claude Code,輸入 `/mcp` 應該能看到 `mes-db` 已連線、有 9 個工具。

## 3. 有哪些工具(agent 會自己選,你看得懂即可)

| 工具 | 用途 |
|---|---|
| `list_connections` | 看有哪些資料庫可查(目前:MES DB2、Oracle) |
| `search_metadata` | **關鍵字搜表名/欄位名/註解** —— 找表的主要入口 |
| `list_tables` | 列某個 schema 下的表 |
| `get_table_details` | 看表結構:欄位、主鍵、索引、外鍵 |
| `sample_table` | 抽幾筆實際資料看內容長怎樣 |
| `profile_column` | 看欄位的值分佈(適合狀態碼類欄位) |
| `get_glossary` | 查業務語意字典(狀態碼意義、欄位含義) |
| `execute_sql` | 執行 SELECT 查詢 |
| `explain_plan` | 看 SQL 執行計畫(查大表前確認不會太慢) |

## 4. 建議的問法

**找表**:MES 表很多(數千張),直接描述業務名詞讓 agent 去搜:

> 「幫我找跟 lot hold 相關的表」

agent 會用 `search_metadata` 搜 HOLD 關鍵字,比你自己翻快得多。

**看懂代碼欄位**:

> 「WIPLOT 的 LOT_STS 欄位有哪些值?各代表什麼?」

agent 會用 `profile_column` 看實際值分佈,再用 `get_glossary` 查字典。
如果字典裡沒有,它會把推斷結果告訴你——**請順手請它把結論補進字典**(見第 6 節)。

**查資料**:

> 「查 LOT123456 在這個月的過站紀錄,照時間排序」

**查很大的表之前**:

> 「先看一下這個查詢的執行計畫會不會全表掃描」

## 5. 限制(碰到時就是設計如此,不是壞掉)

| 限制 | 說明 |
|---|---|
| 只能查,不能改 | 只允許 SELECT;INSERT/UPDATE/DELETE 一律被拒絕 |
| 單次最多 100 筆(可要求至 1000) | 超過的部分會被截斷,結果會標 `truncated: true` |
| 查詢超過 30 秒會被中斷 | 請縮小範圍或先看執行計畫 |
| 高基數欄位不能做值分佈 | 對 LOT_ID 這種幾乎不重複的欄位,`profile_column` 會拒絕 |
| 資料是 test 區的 | 不是 production 即時資料 |

## 6. 語意字典:大家一起養

DB 裡查得到「LOT_STS 有 W1 這個值」,查不到「W1 = Hold」——那種知識在系統程式碼和老同事腦中。
`glossary.yml`(在 server 專案目錄)就是集中存放這些知識的地方:

```yaml
LOT_STS:
  description: Lot 狀態碼
  values:
    W1: "Hold"
    R0: "Run"
```

- 任何人搞懂一個代碼的意義,就補一條進去(改完**立即生效**,不用重啟 server)
- agent 查不到條目時會主動提醒你補
- 字典越完整,所有人的 agent 就越聰明

## 7. 常見問題

**Q:agent 說找不到表?**
換個關鍵字再搜(表名常是縮寫,試試 WIP、LOT、EQP 這類簡碼),或問 agent「用 XXX 的縮寫再搜一次」。

**Q:查詢被拒絕,訊息說只允許 SELECT?**
正常,這個服務是唯讀的。需要改資料請走原本的流程。

**Q:回傳筆數不夠?**
跟 agent 說「最多回 1000 筆」,或請它加條件縮小範圍後分次查。

**Q:`/mcp` 看不到 mes-db?**
確認 server 位址是否正確、服務是否啟動中,找維運同事確認。
