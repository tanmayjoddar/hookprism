package com.hookprism.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.net.URI;

/**
 * Converts a Neon/Heroku-style DATABASE_URL (postgresql://user:pass@host/db)
 * into a JDBC DataSource when spring.datasource.url is not explicitly configured.
 */
@Configuration
@ConditionalOnProperty(name = "DATABASE_URL")
public class DatabaseConfig {

    @Bean
    @ConditionalOnMissingBean(DataSource.class)
    public DataSource dataSource(@Value("${DATABASE_URL}") String databaseUrl) {
        String normalized = databaseUrl.trim();
        if (normalized.startsWith("jdbc:")) {
            HikariDataSource ds = new HikariDataSource();
            ds.setJdbcUrl(normalized);
            return ds;
        }

        URI uri = URI.create(normalized);
        String userInfo = uri.getUserInfo();
        String username = null;
        String password = null;
        if (userInfo != null && userInfo.contains(":")) {
            String[] parts = userInfo.split(":", 2);
            username = parts[0];
            password = parts[1];
        }

        int port = uri.getPort() > 0 ? uri.getPort() : 5432;
        String query = uri.getQuery() != null ? "?" + uri.getQuery() : "";
        String jdbcUrl = "jdbc:postgresql://" + uri.getHost() + ":" + port + uri.getPath() + query;

        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(jdbcUrl);
        if (username != null) {
            ds.setUsername(username);
        }
        if (password != null) {
            ds.setPassword(password);
        }
        ds.setMaximumPoolSize(5);
        return ds;
    }
}
