package com.hookprism.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hookprism.exception.ApiException;
import com.hookprism.model.CapturedRequest;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * JDBC repository for captured HTTP webhook requests (method, path, headers, query params, raw & parsed body).
 */
@Repository
public class RequestRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final BinRepository binRepository;
    private final boolean isPostgres;

    public RequestRepository(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            BinRepository binRepository,
            DataSource dataSource) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.binRepository = binRepository;
        this.isPostgres = detectPostgres(dataSource);
    }

    private boolean detectPostgres(DataSource dataSource) {
        try (Connection conn = dataSource.getConnection()) {
            return conn.getMetaData().getDatabaseProductName().toLowerCase().contains("postgres");
        } catch (Exception e) {
            return false;
        }
    }

    private final RowMapper<CapturedRequest> rowMapper = (rs, rowNum) -> {
        CapturedRequest req = new CapturedRequest();
        req.setId(rs.getInt("id"));
        req.setBinId(rs.getInt("bin_id"));

        Timestamp ts = rs.getTimestamp("received_at");
        if (ts != null) {
            req.setReceivedAt(ts.toInstant());
        }

        req.setHttpMethod(rs.getString("http_method"));
        req.setHttpPath(rs.getString("http_path"));
        req.setHeaders(parseMap(rs.getString("headers")));
        req.setQueryParams(parseMap(rs.getString("query_params")));
        req.setRawBody(rs.getString("raw_body"));
        req.setBody(parseBody(rs.getString("body")));
        req.setIp(rs.getString("ip"));
        req.setMongoId(rs.getString("mongo_id"));
        return req;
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

    private Object parseBody(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return json;
        }
    }

    public CapturedRequest createRequest(
            int binId,
            String httpMethod,
            String httpPath,
            Map<String, Object> headers,
            Map<String, Object> queryParams,
            String rawBody,
            Object body,
            String ip) {
        try {
            String headersJson = objectMapper.writeValueAsString(headers != null ? headers : Collections.emptyMap());
            String queryJson = objectMapper.writeValueAsString(queryParams != null ? queryParams : Collections.emptyMap());
            String bodyJson = body != null ? objectMapper.writeValueAsString(body) : null;
            String mongoId = String.valueOf(System.currentTimeMillis());

            String sql = isPostgres
                    ? "INSERT INTO requests (bin_id, http_method, http_path, headers, query_params, raw_body, body, ip, mongo_id) "
                      + "VALUES (?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, CAST(? AS jsonb), ?, ?)"
                    : "INSERT INTO requests (bin_id, http_method, http_path, headers, query_params, raw_body, body, ip, mongo_id) "
                      + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
                ps.setInt(1, binId);
                ps.setString(2, httpMethod);
                ps.setString(3, httpPath);
                ps.setString(4, headersJson);
                ps.setString(5, queryJson);
                ps.setString(6, rawBody != null ? rawBody : "");
                ps.setString(7, bodyJson);
                ps.setString(8, ip != null ? ip : "");
                ps.setString(9, mongoId);
                return ps;
            }, keyHolder);

            Number id = (Number) keyHolder.getKeys().get("id");
            return getRequest(id.intValue());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("Error creating request: " + e.getMessage(), 500);
        }
    }

    public List<CapturedRequest> getAllRequestsInBin(String binPath) {
        int binId = binRepository.getBinId(binPath);
        try {
            return jdbc.query(
                    "SELECT * FROM requests WHERE bin_id = ? ORDER BY received_at DESC",
                    rowMapper,
                    binId
            );
        } catch (Exception e) {
            throw new ApiException("Error fetching requests: " + e.getMessage(), 500);
        }
    }

    public CapturedRequest getRequest(int requestId) {
        List<CapturedRequest> rows = jdbc.query("SELECT * FROM requests WHERE id = ?", rowMapper, requestId);
        if (rows.isEmpty()) {
            throw new ApiException("Request does not exist", 404);
        }
        return rows.get(0);
    }

    public boolean deleteRequest(int requestId) {
        try {
            int deleted = jdbc.update("DELETE FROM requests WHERE id = ?", requestId);
            return deleted > 0;
        } catch (Exception e) {
            throw new ApiException("Error deleting request: " + e.getMessage(), 500);
        }
    }

    public int deleteAllRequestsInBin(String binPath) {
        int binId = binRepository.getBinId(binPath);
        try {
            return jdbc.update("DELETE FROM requests WHERE bin_id = ?", binId);
        } catch (Exception e) {
            throw new ApiException("Error deleting all requests: " + e.getMessage(), 500);
        }
    }
}
