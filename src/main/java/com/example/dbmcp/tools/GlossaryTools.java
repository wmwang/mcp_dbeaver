package com.example.dbmcp.tools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.dbmcp.config.McpDbProperties;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

/**
 * 業務語意字典：DB 查不到的「意義」放這裡（狀態碼對照、欄位業務含義、表的用途）。
 * 內容由團隊維護在 glossary.yml，每次查詢即時重讀，改字典不用重啟 server。
 */
@Component
public class GlossaryTools {

    private final McpDbProperties props;

    public GlossaryTools(McpDbProperties props) {
        this.props = props;
    }

    @McpTool(name = "get_glossary", description = """
            查詢團隊維護的業務語意字典：狀態碼意義（如 LOT_STS 的 W1=Hold）、欄位業務含義、表的用途與 join 關係。
            profile_column 看到看不懂的代碼值、或不確定表/欄位的業務意義時，先查這裡。""")
    public Map<String, Object> getGlossary(
            @McpToolParam(description = "關鍵字：表名、欄位名或代碼值，例如 LOT_STS、WIPLOT、HOLD", required = true) String keyword) {
        Map<String, Object> dict = load();
        if (dict.isEmpty()) {
            return Map.of("matches", Map.of(),
                    "hint", "語意字典目前是空的（" + props.getGlossaryPath() + "），請團隊逐步補充。");
        }
        String kw = keyword.toUpperCase();
        Map<String, Object> matches = new LinkedHashMap<>();
        dict.forEach((key, entry) -> {
            if (key.toUpperCase().contains(kw)
                    || String.valueOf(entry).toUpperCase().contains(kw)) {
                matches.put(key, entry);
            }
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("matches", matches);
        if (matches.isEmpty()) {
            out.put("hint", "字典中沒有「" + keyword + "」的條目。若你（agent）已從資料中推斷出其意義，"
                    + "請提醒使用者將結論補進 " + props.getGlossaryPath() + "，之後的查詢就能直接受益。");
        }
        return out;
    }

    private Map<String, Object> load() {
        try {
            Path p = Path.of(props.getGlossaryPath());
            if (!Files.exists(p)) {
                return Map.of();
            }
            Map<String, Object> dict = new Yaml().load(Files.readString(p));
            return dict == null ? Map.of() : dict;
        } catch (Exception e) {
            return Map.of("error", "glossary 讀取失敗: " + e.getMessage());
        }
    }
}
