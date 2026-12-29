package com.sizylift.backend.sync;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.sizylift.backend.PostgresIntegrationTest;
import com.sizylift.backend.access.service.AccessPolicy;
import com.sizylift.backend.publication.dto.payload.BodyWeightPayloadV1;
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

/** Журнал веса тела (docs/sync.md, «Вес тела»): только sync v2, в ленту — только владельцу. */
@SpringBootTest
@AutoConfigureMockMvc
class BodyWeightSyncApiTest extends PostgresIntegrationTest {

    static final String ISSUER = "http://keycloak.test/realms/sizylift";
    static final Instant T10 = Instant.parse("2026-12-03T07:30:00Z");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    String subject;
    UUID id;

    @BeforeEach
    void newUserAndEntry() {
        subject = UUID.randomUUID().toString();
        id = UUID.randomUUID();
    }

    @Test
    void ownerStoresAWeighingAndGetsItBackAsTheSharedFixture() throws Exception {
        var fixture = fixture();

        var result = push(item(fixture, false)).get(0);

        assertThat(result.get("status").asString()).isEqualTo("accepted");
        var change = read().get("changes").get(0);
        assertThat(change.get("type").asString()).isEqualTo("body_weight");
        assertThat(change.get("id").asString()).isEqualTo(id.toString());
        assertThat(change.get("kind").asString()).isEqualTo("upsert");
        assertThat(json.treeToValue(change.get("payload"), BodyWeightPayloadV1.class))
                .isEqualTo(json.treeToValue(fixture, BodyWeightPayloadV1.class));
        assertThat(change.get("payload").propertyNames()).containsExactlyInAnyOrderElementsOf(
                fixture.propertyNames());
    }

    @Test
    void aNewWeightOfTheDayAndATombstoneAreStored() throws Exception {
        var fixture = fixture();
        var base = push(item(fixture, false)).get(0).get("revision").asLong();
        fixture.put("weightGrams", 82100);
        fixture.putNull("note");
        fixture.put("updatedAt", "2026-12-03T09:00:00.000Z");
        var changed = item(fixture, false);
        changed.put("baseRevision", base);
        changed.put("clientVersion", 2);
        changed.put("changedAt", "2026-12-03T09:00:00Z");

        var accepted = push(changed).get(0);

        assertThat(accepted.get("status").asString()).isEqualTo("accepted");
        assertThat(jdbc.queryForObject("SELECT weight_grams FROM sizylift.body_weight WHERE user_id = ? AND id = ?",
                Integer.class, userId(), id)).isEqualTo(82100);

        var tombstone = item(null, true);
        tombstone.put("baseRevision", accepted.get("revision").asLong());
        tombstone.put("clientVersion", 3);
        tombstone.put("changedAt", "2026-12-03T10:00:00Z");
        assertThat(push(tombstone).get(0).get("status").asString()).isEqualTo("accepted");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sizylift.body_weight WHERE user_id = ?", Long.class,
                userId())).isZero();
    }

    @Test
    void invalidWeighingsAreRejected() throws Exception {
        var tooLight = fixture();
        tooLight.put("weightGrams", 19999);
        var noDay = fixture();
        noDay.remove("measuredOn");
        var longNote = fixture();
        longNote.put("note", "а".repeat(201));
        var noNote = fixture();
        noNote.putNull("note");

        var results = push(item(tooLight, false), withId(item(noDay, false)), withId(item(longNote, false)),
                withId(item(noNote, false)));

        assertThat(results.get(0).get("error").asString()).isEqualTo("invalid_payload");
        assertThat(results.get(1).get("error").asString()).isEqualTo("invalid_payload");
        assertThat(results.get(2).get("error").asString()).isEqualTo("invalid_payload");
        assertThat(results.get(3).get("status").asString()).isEqualTo("accepted");
    }

    @Test
    void legacyPublicationDoesNotTakeWeighings() throws Exception {
        var item = new HashMap<String, Object>();
        item.put("type", "body_weight");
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
    void coachFeedDoesNotCarryTheJournal() {
        assertThat(AccessPolicy.coachVisibleTypes(true)).doesNotContain("body_weight");
        assertThat(AccessPolicy.coachReadableTypes(false)).contains("body_weight");
    }

    private Map<String, Object> withId(Map<String, Object> item) {
        item.put("id", UUID.randomUUID());
        return item;
    }

    private Map<String, Object> item(JsonNode payload, boolean deleted) {
        var item = new HashMap<String, Object>();
        item.put("type", "body_weight");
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
        try (var input = new ClassPathResource("publication/body_weight.v1.json").getInputStream()) {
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
