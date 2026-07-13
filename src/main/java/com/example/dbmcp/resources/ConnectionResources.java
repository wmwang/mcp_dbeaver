package com.example.dbmcp.resources;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.dbmcp.config.ConnectionRegistry;
import tools.jackson.databind.ObjectMapper;

import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.stereotype.Component;

/**
 * 連線清單以 Resource 形式提供，client 可主動掛進 context，
 * agent 不需要先呼叫 list_connections 才知道有哪些資料庫可查。
 */
@Component
public class ConnectionResources {

    private final ConnectionRegistry registry;
    private final ObjectMapper objectMapper;

    public ConnectionResources(ConnectionRegistry registry, ObjectMapper objectMapper) {
        this.registry = registry;
        this.objectMapper = objectMapper;
    }

    @McpResource(
            uri = "db://connections",
            name = "connections",
            title = "資料庫連線清單",
            description = "所有已設定的資料庫連線（connectionId、DB 類型、說明、唯讀狀態）",
            mimeType = "application/json")
    public String connections() throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        registry.definitions().forEach((id, def) -> out.put(id, Map.of(
                "dialect", def.getDialect().name(),
                "description", def.getDescription(),
                "readOnly", def.isReadOnly(),
                "allowDml", def.isAllowDml())));
        return objectMapper.writeValueAsString(out);
    }
}
