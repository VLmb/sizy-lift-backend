package com.sizylift.backend.sync;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.sizylift.backend.PostgresIntegrationTest;
import com.sizylift.backend.access.service.AccessPolicy;
import com.sizylift.backend.publication.dto.payload.AchievementPayloadV1;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Медали за разрядные нормативы (docs/sync.md, «Медали»): только sync v2, только владельцу. */
@SpringBootTest
@AutoConfigureMockMvc
class AchievementSyncApiTest extends PostgresIntegrationTest {

    static final String ISSUER = "http://keycloak.test/realms/sizylift";
    static final Instant T10 = Instant.parse("2026-12-03T18:00:00Z");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    String subject;
    UUID id;

    @BeforeEach
    void newUserAndMedal() {
        subject = UUID.randomUUID().toString();
        id = UUID.randomUUID();
    }

    @Test
    void ownerStoresAMedalAndGetsItBackAsTheSharedFixture() throws Exception {
        var fixture = fixture();

        var result = push(item(fixture, false)).get(0);

        assertThat(result.get("status").asString()).isEqualTo("accepted");
        var change = read().get("changes").get(0);
        assertThat(change.get("type").asString()).isEqualTo("achievement");
        assertThat(change.get("id").asString()).isEqualTo(id.toString());
        assertThat(change.get("kind").asString()).isEqualTo("upsert");
        assertThat(json.treeToValue(change.get("payload"), AchievementPayloadV1.class))
                .isEqualTo(json.treeToValue(fixture, AchievementPayloadV1.class));
        assertThat(change.get("payload").propertyNames()).containsExactlyInAnyOrderElementsOf(
                fixture.propertyNames());
    }

    @Test
    void revocationAndTombstoneAreStored() throws Exception {
        var fixture = fixture();
        var base = push(item(fixture, false)).get(0).get("revision").asLong();
        fixture.put("revokedAt", "2026-12-04T09:00:00.000Z");
        fixture.put("updatedAt", "2026-12-04T09:00:00.000Z");
        var revoked = item(fixture, false);
        revoked.put("baseRevision", base);
        revoked.put("clientVersion", 2);
        revoked.put("changedAt", "2026-12-04T09:00:00Z");

        var accepted = push(revoked).get(0);

        assertThat(accepted.get("status").asString()).isEqualTo("accepted");
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM sizylift.achievement WHERE user_id = ? "
                + "AND id = ?", Boolean.class, userId(), id)).isTrue();

        var tombstone = item(null, true);
        tombstone.put("baseRevision", accepted.get("revision").asLong());
        tombstone.put("clientVersion", 3);
        tombstone.put("changedAt", "2026-12-04T10:00:00Z");
        assertThat(push(tombstone).get(0).get("status").asString()).isEqualTo("accepted");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sizylift.achievement WHERE user_id = ?", Long.class,
                userId())).isZero();
    }

    @Test
    void invalidMedalsAreRejected() throws Exception {
        var noWorkout = fixture();
        noWorkout.putNull("workoutId");
        var unknownRank = fixture();
        unknownRank.put("rank", "1j");
        var manual = fixture();
        manual.putNull("workoutId");
        manual.put("origin", "manual");
        manual.put("place", "Кубок области");

        var results = push(item(noWorkout, false), withId(item(unknownRank, false)), withId(item(manual, false)));

        assertThat(results.get(0).get("error").asString()).isEqualTo("invalid_payload");
        assertThat(results.get(1).get("error").asString()).isEqualTo("invalid_payload");
        assertThat(results.get(2).get("status").asString()).isEqualTo("accepted");
    }

    @Test
    void legacyPublicationDoesNotTakeMedals() throws Exception {
        var item = new HashMap<String, Object>();
        item.put("type", "achievement");
        item.put("id", id);
        item.put("version", 1);
        item.put("schemaVersion", 1);
        item.put("deleted", false);
        item.put("payload", fixture());
        var body = mvc.perform(post("/api/v1/publication/batch").with(token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("items", List.of(item)))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(json.readTree(body).get("results").get(0).get("error").asString()).isEqualTo("unsupported_type");
    }

    @Test
    void coachNeverSeesMedals() {
        assertThat(AccessPolicy.COACH_VISIBLE).doesNotContain("achievement");
        assertThat(AccessPolicy.HEALTH).doesNotContain("achievement");
    }

    private Map<String, Object> withId(Map<String, Object> item) {
        item.put("id", UUID.randomUUID());
        return item;
    }

    private Map<String, Object> item(JsonNode payload, boolean deleted) {
        var item = new HashMap<String, Object>();
        item.put("type", "achievement");
        item.put("id", id);
        item.put("baseRevision", 0);
        item.put("changedAt", T10.toString());
        item.put("clientId", "phone-1");
        item.put("clientVersion", 1);
        item.put("schemaVersion", 1);
        item.put("deleted", deleted);
        if (!deleted) {
            item.put("payload", payload);
        }
        return item;
    }

    @SafeVarargs
    private JsonNode push(Map<String, Object>... items) throws Exception {
        var body = mvc.perform(post("/api/v2/sync/push").with(token()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("items", List.of(items)))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("results");
    }

    private JsonNode read() throws Exception {
        var body = mvc.perform(get("/api/v2/sync/changes").param("after", "0").param("limit", "10").with(token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private ObjectNode fixture() throws Exception {
        try (var input = new ClassPathResource("publication/achievement.v1.json").getInputStream()) {
            return (ObjectNode) json.readTree(input);
        }
    }

    private UUID userId() {
        return jdbc.queryForObject("SELECT id FROM sizylift.user_account WHERE issuer = ? AND subject = ?",
                UUID.class, ISSUER, subject);
    }

    private JwtRequestPostProcessor token() {
        return jwt().jwt(token -> token.issuer(ISSUER).subject(subject).claim("email", subject + "@example.com"));
    }
}
