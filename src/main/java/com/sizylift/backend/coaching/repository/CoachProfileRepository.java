package com.sizylift.backend.coaching.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Профиль тренера и его фото. */
@Repository
public class CoachProfileRepository {

    private static final String SELECT = """
            SELECT about, telegram, phone, email FROM sizylift.coach_profile WHERE user_id = ?
            """;
    private static final String SAVE = """
            INSERT INTO sizylift.coach_profile (user_id, about, telegram, phone, email) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (user_id) DO UPDATE SET about = excluded.about, telegram = excluded.telegram,
                phone = excluded.phone, email = excluded.email, updated_at = now()
            """;
    private static final String PHOTO_IDS = """
            SELECT id FROM sizylift.coach_photo WHERE user_id = ? AND position IS NOT NULL ORDER BY position
            """;
    private static final String INSERT_PHOTO = """
            INSERT INTO sizylift.coach_photo (id, user_id, jpeg) VALUES (?, ?, ?)
            """;
    private static final String DELETE_OLD_DRAFTS = """
            DELETE FROM sizylift.coach_photo WHERE id IN (
                SELECT id FROM sizylift.coach_photo WHERE user_id = ? AND position IS NULL
                ORDER BY created_at DESC, id OFFSET ?)
            """;
    private static final String DELETE_OTHERS = """
            DELETE FROM sizylift.coach_photo WHERE user_id = ? AND NOT (id = ANY (?::uuid[]))
            """;
    private static final String PLACE_PHOTO = """
            UPDATE sizylift.coach_photo SET position = ? WHERE user_id = ? AND id = ?
            """;
    private static final String READ_OWN = "SELECT jpeg FROM sizylift.coach_photo WHERE id = ? AND user_id = ?";
    private static final String READ_AS_ATHLETE = """
            SELECT p.jpeg FROM sizylift.coach_photo p
            JOIN sizylift.coaching_link l ON l.coach_user_id = p.user_id AND l.ended_at IS NULL
            WHERE p.id = ? AND p.position IS NOT NULL AND l.athlete_user_id = ?
            """;
    private static final String READ_PLACED = """
            SELECT jpeg FROM sizylift.coach_photo WHERE id = ? AND user_id = ? AND position IS NOT NULL
            """;

    private final JdbcTemplate jdbc;

    public CoachProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Заполненные поля профиля; не заполнено — {@code null}. */
    public record Details(String about, String telegram, String phone, String email) {
    }

    public Optional<Details> find(UUID coachId) {
        return jdbc.query(SELECT, CoachProfileRepository::details, coachId).stream().findFirst();
    }

    public void save(UUID coachId, Details details) {
        jdbc.update(SAVE, coachId, details.about(), details.telegram(), details.phone(), details.email());
    }

    public List<UUID> photoIds(UUID coachId) {
        return jdbc.query(PHOTO_IDS, (row, n) -> row.getObject("id", UUID.class), coachId);
    }

    /** Новое фото ещё не в профиле; из незаконченных загрузок остаются {@code draftsKept} последних. */
    public void insertPhoto(UUID coachId, UUID photoId, byte[] jpeg, int draftsKept) {
        jdbc.update(INSERT_PHOTO, photoId, coachId, jpeg);
        jdbc.update(DELETE_OLD_DRAFTS, coachId, draftsKept);
    }

    /** Оставляет только {@code photoIds} в этом порядке; {@code false} — среди них есть не свои. */
    public boolean arrangePhotos(UUID coachId, List<UUID> photoIds) {
        for (var position = 0; position < photoIds.size(); position++) {
            if (jdbc.update(PLACE_PHOTO, position, coachId, photoIds.get(position)) != 1) {
                return false;
            }
        }
        jdbc.update(DELETE_OTHERS, coachId, photoIds.toArray(UUID[]::new));
        return true;
    }

    public Optional<byte[]> readOwn(UUID coachId, UUID photoId) {
        return read(READ_OWN, photoId, coachId);
    }

    /** Фото своего нынешнего тренера; после разрыва связи — пусто. */
    public Optional<byte[]> readAsAthlete(UUID athleteId, UUID photoId) {
        return read(READ_AS_ATHLETE, photoId, athleteId);
    }

    /** Фото из сохранённого профиля этого тренера. */
    public Optional<byte[]> readPlaced(UUID coachId, UUID photoId) {
        return read(READ_PLACED, photoId, coachId);
    }

    private Optional<byte[]> read(String sql, UUID photoId, UUID userId) {
        return jdbc.query(sql, (row, n) -> row.getBytes("jpeg"), photoId, userId).stream().findFirst();
    }

    private static Details details(ResultSet row, int rowNumber) throws SQLException {
        return new Details(row.getString("about"), row.getString("telegram"), row.getString("phone"),
                row.getString("email"));
    }
}
