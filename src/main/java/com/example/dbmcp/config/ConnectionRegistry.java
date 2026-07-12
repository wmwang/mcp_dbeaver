package com.example.dbmcp.config;

import java.util.LinkedHashMap;
import java.util.Map;

import javax.sql.DataSource;

import com.example.dbmcp.dialect.Db2Dialect;
import com.example.dbmcp.dialect.Dialect;
import com.example.dbmcp.dialect.OracleDialect;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ConnectionRegistry implements DisposableBean {

    private final Map<String, HikariDataSource> pools = new LinkedHashMap<>();
    private final Map<String, Dialect> dialects = new LinkedHashMap<>();
    private final McpDbProperties props;

    public ConnectionRegistry(McpDbProperties props) {
        this.props = props;
        props.getConnections().forEach((id, def) -> {
            HikariConfig cfg = new HikariConfig();
            cfg.setPoolName("mcp-" + id);
            cfg.setJdbcUrl(def.getUrl());
            cfg.setUsername(def.getUsername());
            cfg.setPassword(def.getPassword());
            cfg.setReadOnly(def.isReadOnly());
            cfg.setMaximumPoolSize(3);
            cfg.setMinimumIdle(0);
            cfg.setConnectionTimeout(10_000);
            cfg.setMaxLifetime(600_000);
            // 啟動時某個 DB 連不上不要讓整個 server 起不來
            cfg.setInitializationFailTimeout(-1);
            pools.put(id, new HikariDataSource(cfg));
            dialects.put(id, switch (def.getDialect()) {
                case DB2 -> new Db2Dialect();
                case ORACLE -> new OracleDialect();
            });
        });
    }

    public DataSource dataSource(String connectionId) {
        HikariDataSource ds = pools.get(connectionId);
        if (ds == null) {
            throw new IllegalArgumentException(
                    "未知的 connectionId: " + connectionId + "，可用連線: " + pools.keySet());
        }
        return ds;
    }

    public Dialect dialect(String connectionId) {
        dataSource(connectionId);
        return dialects.get(connectionId);
    }

    public JdbcTemplate jdbc(String connectionId, int maxRows) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource(connectionId));
        jdbc.setMaxRows(maxRows);
        jdbc.setQueryTimeout(props.getQueryTimeoutSeconds());
        return jdbc;
    }

    public McpDbProperties.ConnectionDef definition(String connectionId) {
        return props.getConnections().get(connectionId);
    }

    public Map<String, McpDbProperties.ConnectionDef> definitions() {
        return props.getConnections();
    }

    @Override
    public void destroy() {
        pools.values().forEach(HikariDataSource::close);
    }
}
