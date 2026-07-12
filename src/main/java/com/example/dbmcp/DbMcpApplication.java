package com.example.dbmcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

// 連線池由 ConnectionRegistry 自行管理（多 DB），排除單一 DataSource 的自動設定
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class DbMcpApplication {

    public static void main(String[] args) {
        SpringApplication.run(DbMcpApplication.class, args);
    }
}
