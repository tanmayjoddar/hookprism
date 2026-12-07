package com.hookprism.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hookprism.exception.ApiException;
import com.hookprism.model.Bin;
import com.hookprism.model.ChaosConfig;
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
import java.util.List;

/**
 * JDBC repository for webhook bins and their per-bin Chaos Mock configuration.
 * Detects Postgres vs H2 at startup so JSONB casts work in production while tests run on H2.
 */
@Repository
public class BinRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final boolean isPostgres;

    public BinRepository(JdbcTemplate jdbc, ObjectMapper objectMapper, DataSource dataSource) {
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

    private final RowMapper<Bin> rowMapper = this::mapRow;

    private Bin mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Bin bin = new Bin();
        bin.setId(rs.getInt("id"));
        bin.setBinPath(rs.getString("bin_path"));

        Timestamp ts = rs.getTimestamp("created_at");
        if (ts != null) {
            bin.setCreatedAt(ts.toInstant());
        }

        String chaosJson = rs.getString("chaos_config");
        if (chaosJson != null && !chaosJson.isBlank()) {
            try {
                bin.setChaosConfig(objectMapper.readValue(chaosJson, ChaosConfig.class));
            } catch (Exception e) {
                bin.setChaosConfig(ChaosConfig.defaultConfig());
            }
        } else {
            bin.setChaosConfig(ChaosConfig.defaultConfig());
        }
        return bin;
    }

    public List<Bin> createBin(String binPath) {
        try {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO bins (bin_path) VALUES (?)",
                        Statement.RETURN_GENERATED_KEYS
                );
                ps.setString(1, binPath);
                return ps;
            }, keyHolder);

            Number id = (Number) keyHolder.getKeys().get("id");
            return jdbc.query("SELECT * FROM bins WHERE id = ?", rowMapper, id.intValue());
        } catch (Exception e) {
            throw new ApiException("Error creating bin: " + e.getMessage(), 500);
        }
    }

    public Bin getBin(String binPath) {
        List<Bin> rows = jdbc.query("SELECT * FROM bins WHERE bin_path = ?", rowMapper, binPath);
        if (rows.isEmpty()) {
            throw new ApiException("Bin does not exist", 404);
        }
        return rows.get(0);
    }

    public int getBinId(String binPath) {
        return getBin(binPath).getId();
    }

    public Bin updateBinChaos(String binPath, ChaosConfig chaosConfig) {
        try {
            String json = objectMapper.writeValueAsString(chaosConfig);
            String sql = isPostgres
                    ? "UPDATE bins SET chaos_config = CAST(? AS jsonb) WHERE bin_path = ?"
                    : "UPDATE bins SET chaos_config = ? WHERE bin_path = ?";

            int updated = jdbc.update(sql, json, binPath);
            if (updated == 0) {
                throw new ApiException("Bin does not exist", 404);
            }
            return getBin(binPath);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("Error updating chaos configuration: " + e.getMessage(), 500);
        }
    }

    public boolean deleteBin(String binPath) {
        try {
            int deleted = jdbc.update("DELETE FROM bins WHERE bin_path = ?", binPath);
            return deleted > 0;
        } catch (Exception e) {
            throw new ApiException("Error deleting bin: " + e.getMessage(), 500);
        }
    }
}
