package com.sizylift.backend.photo.repository;

import java.util.Optional;
import java.util.UUID;

import com.sizylift.backend.photo.dto.AvatarVersion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AvatarRepository {
    private static final String STATE = "SELECT version, jpeg IS NULL FROM sizylift.athlete_avatar WHERE user_id = ?";
    private static final String READ = """
            SELECT jpeg FROM sizylift.athlete_avatar WHERE user_id = ? AND version = ? AND jpeg IS NOT NULL
            """;
    private static final String CREATE = """
            INSERT INTO sizylift.athlete_avatar (user_id, version, jpeg) VALUES (?, ?, ?)
            ON CONFLICT (user_id) DO NOTHING
            """;
    private static final String UPDATE = """
            UPDATE sizylift.athlete_avatar SET version = ?, jpeg = ? WHERE user_id = ? AND version = ?
            """;
    private final JdbcTemplate jdbc;

    public AvatarRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AvatarVersion> state(UUID owner) {
        return jdbc.query(STATE, (rs, i) -> new AvatarVersion(rs.getObject(1, UUID.class), rs.getBoolean(2)),
                owner).stream().findFirst();
    }

    public Optional<byte[]> read(UUID owner, UUID version) {
        return jdbc.query(READ, (rs, i) -> rs.getBytes(1), owner, version).stream().findFirst();
    }

    public boolean replace(UUID owner, UUID base, UUID version, byte[] jpeg) {
        return base == null ? jdbc.update(CREATE, owner, version, jpeg) == 1
                : jdbc.update(UPDATE, version, jpeg, owner, base) == 1;
    }
}
