package com.sizylift.backend.historyimport;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.sizylift.backend.PostgresIntegrationTest;
import com.sizylift.backend.historyimport.model.HistoryImportModel;
import com.sizylift.backend.historyimport.model.HistoryImportModel.Reply;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Импорт истории (docs/history-import.md): карта колонок и разбор текста, лимиты, проверка ответа модели. */
@SpringBootTest(properties = "sizylift.history-import.daily-limit=3")
@AutoConfigureMockMvc
class HistoryImportApiTest extends PostgresIntegrationTest {

    static final String ISSUER = "http://keycloak.test/realms/sizylift";
    static final List<String> HEADER = List.of("Date", "Workout Name", "Exercise Name", "Set Order", "Weight (lbs)",
            "Reps", "Notes");
    static final List<List<String>> ROWS = List.of(
            List.of("03/12/2024 18:02", "Push", "Bench Press (Barbell)", "1", "135", "8", ""),
            List.of("03/12/2024 18:02", "Push", "Bench Press (Barbell)", "2", "185", "5", "hard"));

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @MockitoBean
    HistoryImportModel model;

    String subject;

    @BeforeEach
    void newUser() {
        subject = UUID.randomUUID().toString();
        when(model.available()).thenReturn(true);
    }

    @Test
    void mapsColumnsFromTheHeaderAndAFewRowsOnly() throws Exception {
        reply("""
                ```json
                {"layout": "sets", "date": 0, "workout": 1, "exercise": 2, "setOrder": 3, "weight": 4, "reps": 5,
                 "sets": 9, "rpe": null, "note": 6, "duration": null, "distance": null, "setType": null,
                 "warmupValues": [], "weightUnit": "lb", "dateOrder": "mdy"}
                ```""");

        var body = columns(HEADER, ROWS).andExpect(status().isOk()).andReturn();
        var result = json.readTree(body.getResponse().getContentAsString());

        assertThat(result.get("date").asInt()).isZero();
        assertThat(result.get("exercise").asInt()).isEqualTo(2);
        assertThat(result.get("weight").asInt()).isEqualTo(4);
        assertThat(result.get("note").asInt()).isEqualTo(6);
        // A count of sets means nothing in a row a set: dropped, not trusted.
        assertThat(result.get("sets").isNull()).isTrue();
        assertThat(result.get("weightUnit").asString()).isEqualTo("lb");
        assertThat(result.get("dateOrder").asString()).isEqualTo("mdy");
        var message = ArgumentCaptor.forClass(String.class);
        verify(model).complete(anyString(), message.capture());
        var sent = json.readTree(message.getValue());
        assertThat(sent.get("header").size()).isEqualTo(HEADER.size());
        assertThat(sent.get("rows").size()).isEqualTo(2);
    }

    @Test
    void refusesAGuessedMapAndAFileWithoutDates() throws Exception {
        reply("{\"layout\": \"sets\", \"date\": 0, \"exercise\": 0, \"weight\": 4}");
        assertFailure(columns(HEADER, ROWS), 502, "history_import_model_failed");

        reply("{\"layout\": \"sets\", \"date\": 0, \"exercise\": 12, \"weight\": 4}");
        assertFailure(columns(HEADER, ROWS), 502, "history_import_model_failed");

        reply("{\"error\": \"not_a_training_log\"}");
        assertFailure(columns(HEADER, ROWS), 422, "history_columns_not_found");
    }

    @Test
    void sendsNothingTooBigToTheModel() throws Exception {
        var many = java.util.Collections.nCopies(41, ROWS.getFirst());
        assertFailure(columns(HEADER, many), 400, "invalid_history_import");
        assertFailure(text("а".repeat(12_001)), 400, "invalid_history_import");
        verify(model, never()).complete(anyString(), anyString());
    }

    @Test
    void turnsTextIntoSetsAndDropsWhatDoesNotFit() throws Exception {
        reply("""
                2026-12-01 | Приседания со штангой | 100 | 5 | 3 | - | 8 | -
                2026-12-01 | Подтягивания | - | 10 | 2 | - | - | с резинкой
                2026-12-01 | Планка | - | - | 1 | 60 | - | -
                - | Жим лёжа | 80 | 5 | 5 | - | - | -
                2026-12-01 | Становая тяга | 180 | 0 | 1 | - | - | -
                2026-12-02 | Жим лёжа | 85,5 | 3""", true);

        var body = text("1.12 присед 100х5х3 @8, подтягивания 2х10 с резинкой, планка минута\nжим 80 5х5")
                .andExpect(status().isOk()).andReturn();
        var result = json.readTree(body.getResponse().getContentAsString());

        var sets = result.get("sets");
        assertThat(sets.size()).isEqualTo(4);
        assertThat(sets.get(0).get("date").asString()).isEqualTo("2026-12-01");
        assertThat(sets.get(0).get("weightKg").decimalValue()).isEqualByComparingTo("100");
        assertThat(sets.get(0).get("sets").asInt()).isEqualTo(3);
        assertThat(sets.get(0).get("rpe").decimalValue()).isEqualByComparingTo("8");
        assertThat(sets.get(1).get("weightKg").isNull()).isTrue();
        assertThat(sets.get(1).get("note").asString()).isEqualTo("с резинкой");
        assertThat(sets.get(2).get("seconds").asInt()).isEqualTo(60);
        assertThat(sets.get(3).get("date").isNull()).isTrue();
        // Zero repetitions fail the check; the cut last line is not read at all.
        assertThat(result.get("skipped").asInt()).isEqualTo(1);
        assertThat(result.get("truncated").asBoolean()).isTrue();
    }

    @Test
    void countsCallsAgainstTheDailyLimit() throws Exception {
        reply("NONE");
        for (int i = 0; i < 3; i++) text("отдых").andExpect(status().isOk());
        assertFailure(text("отдых"), 429, "history_import_daily_limit");
    }

    @Test
    void aSwitchedOffModelSpendsNoLimit() throws Exception {
        when(model.available()).thenReturn(false);
        for (int i = 0; i < 4; i++) assertFailure(text("отдых"), 503, "history_import_disabled");
        when(model.available()).thenReturn(true);
        reply("NONE");
        var body = text("отдых").andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(body.getResponse().getContentAsString()).get("sets").size()).isZero();
    }

    @Test
    void resolvesCatalogIndexesAndRejectsInventedMatches() throws Exception {
        reply("""
                {"matches":[{"source":0,"status":"equivalent","candidates":[1]}]}
                """);
        var body = matches().andExpect(status().isOk()).andReturn();
        assertThat(body.getResponse().getContentAsString()).contains("14000000-0000-4000-8000-000000000002");
        reply("""
                {"matches":[{"source":0,"status":"equivalent","candidates":[99999]}]}
                """);
        assertFailure(matches(), 502, "history_import_model_failed");
        reply("{\"matches\":[]}");
        assertFailure(matches(), 502, "history_import_model_failed");
        assertFailure(matches(), 429, "history_import_daily_limit");
    }

    private ResultActions matches() throws Exception {
        return mvc.perform(post("/api/v2/history-imports/matches").with(token())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"exercises":[{"name":"BB Bench Press","resultType":"weight_reps"}]}
                        """));
    }

    private void reply(String text) {
        reply(text, false);
    }

    private void reply(String text, boolean truncated) {
        when(model.complete(anyString(), anyString())).thenReturn(new Reply(text, truncated, 100, 50));
    }

    private ResultActions columns(List<String> header, List<List<String>> rows) throws Exception {
        return mvc.perform(post("/api/v2/history-imports/columns").with(token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("header", header, "rows", rows))));
    }

    private ResultActions text(String text) throws Exception {
        return mvc.perform(post("/api/v2/history-imports/text").with(token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("text", text, "today", LocalDate.now().toString()))));
    }

    private void assertFailure(ResultActions result, int status, String code) throws Exception {
        var body = result.andExpect(status().is(status)).andReturn().getResponse().getContentAsString();
        JsonNode failure = json.readTree(body);
        assertThat(failure.get("code").asString()).isEqualTo(code);
    }

    private JwtRequestPostProcessor token() {
        return jwt().jwt(token -> token.issuer(ISSUER).subject(subject).claim("email", subject + "@example.com"));
    }
}
