package com.hookprism.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hookprism.exception.ApiException;
import com.hookprism.model.ReplayRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * JDBC repository storing outbound replay execution results (status, response headers/body, latency, errors).
 */
@Repository
public class ReplayRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final boolean isPostgres;

    public ReplayRepository(JdbcTemplate jdbc, ObjectMapper objectMapper, DataSource dataSource) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.isPostgres = detectPostgres(dataSource);
    }

    private boolean detectPostgres(DataSource dataSource) {
        try (Connection conn = dataSource.getConnection()) {
            return conn.getMetaData().getDatabaseProductName().toLowerCase().contains("postgres");
        } catch (Exception e) {
            return false;
        }
    }

    private final RowMapper<ReplayRecord> rowMapper = (rs, rowNum) -> {
        ReplayRecord record = new ReplayRecord();
        record.setId(rs.getInt("id"));
        record.setRequestId(rs.getInt("request_id"));
        record.setTargetUrl(rs.getString("target_url"));
        record.setMethod(rs.getString("method"));
        record.setHeaders(parseMap(rs.getString("headers")));
        record.setBody(rs.getString("body"));

        int status = rs.getInt("response_status");
        record.setResponseStatus(rs.wasNull() ? null : status);

        record.setResponseHeaders(parseMap(rs.getString("response_headers")));
        record.setResponseBody(rs.getString("response_body"));

        int latency = rs.getInt("latency_ms");
        record.setLatencyMs(rs.wasNull() ? null : latency);

        record.setErrorMessage(rs.getString("error_message"));

        Timestamp ts = rs.getTimestamp("created_at");
        if (ts != null) {
            record.setCreatedAt(ts.toInstant());
        }
        return record;
    };

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    public ReplayRecord saveReplay(ReplayRecord record) {
        try {
            String headersJson = objectMapper.writeValueAsString(
                    record.getHeaders() != null ? record.getHeaders() : Collections.emptyMap()
            );
            String respHeadersJson = objectMapper.writeValueAsString(
                    record.getResponseHeaders() != null ? record.getResponseHeaders() : Collections.emptyMap()
            );

            String sql = isPostgres
                    ? "INSERT INTO replays (request_id, target_url, method, headers, body, response_status, response_headers, response_body, latency_ms, error_message) "
                      + "VALUES (?, ?, ?, CAST(? AS jsonb), ?, ?, CAST(? AS jsonb), ?, ?, ?)"
                    : "INSERT INTO replays (request_id, target_url, method, headers, body, response_status, response_headers, response_body, latency_ms, error_message) "
                      + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
                ps.setInt(1, record.getRequestId());
                ps.setString(2, record.getTargetUrl());
                ps.setString(3, record.getMethod());
                ps.setString(4, headersJson);
                ps.setString(5, record.getBody() != null ? record.getBody() : "");

                if (record.getResponseStatus() != null) {
                    ps.setInt(6, record.getResponseStatus());
                } else {
                    ps.setNull(6, Types.INTEGER);
                }

                ps.setString(7, respHeadersJson);
                ps.setString(8, record.getResponseBody() != null ? record.getResponseBody() : "");

                if (record.getLatencyMs() != null) {
                    ps.setInt(9, record.getLatencyMs());
                } else {
                    ps.setNull(9, Types.INTEGER);
                }

                ps.setString(10, record.getErrorMessage());
                return ps;
            }, keyHolder);

            Number id = (Number) keyHolder.getKeys().get("id");
            List<ReplayRecord> saved = jdbc.query("SELECT * FROM replays WHERE id = ?", rowMapper, id.intValue());
            return saved.get(0);
        } catch (Exception e) {
            throw new ApiException("Error saving replay: " + e.getMessage(), 500);
        }
    }

    public List<ReplayRecord> getReplaysForRequest(int requestId) {
        try {
            return jdbc.query(
                    "SELECT * FROM replays WHERE request_id = ? ORDER BY created_at DESC",
                    rowMapper,
                    requestId
            );
        } catch (Exception e) {
            throw new ApiException("Error fetching replays: " + e.getMessage(), 500);
        }
    }
}
