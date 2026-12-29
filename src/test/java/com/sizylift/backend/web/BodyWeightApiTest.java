package com.sizylift.backend.web;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.sizylift.backend.CoachWorkspaceApiSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Журнал веса тела для сайта (docs/web.md): порядок, одна запись на день, права тренера. */
@SpringBootTest
@AutoConfigureMockMvc
class BodyWeightApiTest extends CoachWorkspaceApiSupport {

    static final String PATH = "/api/v2/web/body-weights";

    String athlete;
    UUID athleteId;

    @BeforeEach
    void athlete() throws Exception {
        athlete = newSubject();
        athleteId = userId(athlete);
    }

    @Test
    void ownerReadsTheJournalOldestFirstOneEntryADay() throws Exception {
        var latest = UUID.randomUUID();
        push(athlete, item("body_weight", latest, null, 0, 1, weighing("2026-12-03", 82400, "2026-12-03T09:00:00Z")));
        push(athlete, item("body_weight", UUID.randomUUID(), null, 0, 2,
                weighing("2026-12-03", 83000, "2026-12-03T07:00:00Z")));
        push(athlete, item("body_weight", UUID.randomUUID(), null, 0, 3,
                weighing("2026-11-20", 84000, "2026-11-20T07:00:00Z")));

        var entries = journal(athlete, "");

        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).get("measuredOn").asString()).isEqualTo("2026-11-20");
        assertThat(entries.get(1).get("id").asString()).isEqualTo(latest.toString());
        assertThat(entries.get(1).get("weightGrams").asInt()).isEqualTo(82400);
        assertThat(entries.get(1).get("note").asString()).isEqualTo("утром");
        assertThat(entries.get(1).get("revision").asLong()).isPositive();
    }

    @Test
    void coachReadsButCannotWriteAndOnlyWhileLinked() throws Exception {
        var coach = newSubject();
        var stranger = newSubject();
        var linkId = link(coach, athlete);
        push(athlete, item("body_weight", UUID.randomUUID(), null, 0, 1,
                weighing("2026-12-03", 82400, "2026-12-03T09:00:00Z")));
        var query = "?ownerId=" + athleteId;

        assertThat(journal(coach, query)).hasSize(1);
        assertThat(journal(coach, "")).as("свой журнал тренера").isEmpty();
        call(stranger, get(PATH + query)).andExpect(status().isNotFound());
        var foreign = item("body_weight", UUID.randomUUID(), athleteId, 0, 1,
                weighing("2026-12-04", 90000, "2026-12-04T09:00:00Z"));
        var written = body(call(coach, post("/api/v2/sync/push").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("items", List.of(foreign))))).andExpect(status().isOk()));
        assertThat(written.get("results").get(0).get("error").asString()).isEqualTo("forbidden");
        assertThat(journal(athlete, "")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sizylift.sync_feed WHERE user_id = ? "
                + "AND type = 'body_weight'", Long.class, userId(coach))).as("лента тренера").isZero();

        call(coach, delete("/api/v2/coaching/links/" + linkId)).andExpect(status().isNoContent());
        call(coach, get(PATH + query)).andExpect(status().isNotFound());
    }

    private ObjectNode weighing(String day, int grams, String updatedAt) {
        return json.createObjectNode().put("measuredOn", day).put("weightGrams", grams).put("note", "утром")
                .put("createdAt", updatedAt).put("updatedAt", updatedAt);
    }

    private JsonNode journal(String subject, String query) throws Exception {
        return body(call(subject, get(PATH + query)).andExpect(status().isOk())).get("bodyWeights");
    }
}
