package com.sizylift.backend.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sizylift.backend.CoachWorkspaceApiSupport;
import com.sizylift.backend.security.McpSecurity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Режим тренера в MCP: подопечные, сводки, программа таблицей, правка программы и ответ подопечному. */
@SpringBootTest(properties = "sizylift.mcp.resource=https://api.test/mcp")
@AutoConfigureMockMvc
class McpCoachApiTest extends CoachWorkspaceApiSupport {
    private static final UUID PROGRAM = UUID.fromString("30000000-0000-4000-8000-000000000001");
    private static final String SQUAT = "14000000-0000-4000-8000-000000000001";
    private static final String FRONT_SQUAT = "14000000-0000-4000-8000-000000000040";
    private static final String PATH = "/cycles/0/weeks/0/workouts/0/blocks/0/exercises/0";
    private final String coach = newSubject();
    private final String athlete = newSubject();
    private UUID athleteId;
    private UUID workoutId;

    @BeforeEach
    void coachWithAthlete() throws Exception {
        link(coach, athlete);
        athleteId = userId(athlete);
        push(athlete, item("program", PROGRAM, null, 0, 1, fixture("program")));
        // Подопечный заменил присед фронтальным: подходы остаются связаны с планом.
        var workout = fixture("workout");
        var squat = (ObjectNode) workout.at("/blocks/0/exercises/0");
        squat.put("exerciseId", FRONT_SQUAT).put("exerciseName", "Фронтальный присед");
        workoutId = UUID.randomUUID();
        push(athlete, item("workout", workoutId, null, 0, 2, workout));
        for (var subject : List.of(coach, athlete)) allowChat(subject);
    }

    @Test
    void coachSeesAthletesOnlyOwnAndTableShowsSubstitution() throws Exception {
        var tools = rpc(coach, "tools/list", Map.of()).get("tools").toString();
        assertThat(tools).contains("coach_athletes", "athlete_summary", "program_table", "athleteId");

        var roster = ok(coach, "coach_athletes", Map.of()).get("athletes");
        assertThat(roster.findValuesAsString("athleteId")).containsExactly(athleteId.toString());
        assertThat(roster.get(0).at("/activePrograms/0/name").asString()).isEqualTo("Силовой блок");

        var mine = Map.of("athleteId", athleteId.toString());
        var stranger = newSubject();
        allowChat(stranger);
        assertThat(error(stranger, "list_programs", mine)).isTrue();
        assertThat(error(coach, "change_history", mine)).isTrue();
        assertThat(ok(coach, "list_programs", mine).findValuesAsString("name")).contains("Силовой блок");

        var table =
                ok(coach, "program_table", Map.of("programId", PROGRAM, "athleteId", athleteId));
        var cell = table.at("/days/0/rows/0/cells/0");
        assertThat(table.at("/days/0/rows/0/exercise").asString()).isEqualTo("Присед со штангой");
        assertThat(cell.get("path").asString()).isEqualTo(PATH);
        assertThat(cell.get("performedInstead").asString()).isEqualTo("Фронтальный присед");
        assertThat(cell.get("fact").asString()).startsWith("рабочие ");
        assertThat(table.at("/days/0/workouts/0/state").asString()).isEqualTo("done");

        var summary =
                ok(
                        coach,
                        "athlete_summary",
                        Map.of("athleteId", athleteId, "days", 90));
        assertThat(summary.get("name").asString()).isNotBlank();
        assertThat(summary.at("/workouts").toString()).contains("Фронтальный присед");
        assertThat(error(coach, "athlete_summary", Map.of())).isTrue();
    }

    /** Упражнения одного места в разных неделях — одна строка, хотя порядок в тренировке у них разный. */
    @Test
    void alternatingExercisesShareOneRow() throws Exception {
        var programId = UUID.randomUUID();
        var slotId = UUID.randomUUID().toString();
        var program = (ObjectNode) freshIds(fixture("program"));
        var weeks = (ArrayNode) program.at("/cycles/0/weeks");
        var next = (ObjectNode) freshIds(weeks.get(0).deepCopy());
        next.put("number", 2).put("startDate", "2026-10-19").put("endDate", "2026-10-25").put("position", 1);
        ((ObjectNode) next.at("/workouts/0")).put("workoutDate", "2026-10-21");
        weeks.add(next);
        var first = (ObjectNode) weeks.get(0).at("/workouts/0/blocks/0/exercises/0");
        first.putObject("slot").put("id", slotId).put("variant", 0);
        var blocks = (ArrayNode) next.at("/workouts/0/blocks");
        var warmup = (ObjectNode) freshIds(blocks.get(0).deepCopy());
        blocks.insert(0, warmup);
        ((ObjectNode) blocks.get(1)).put("position", 1);
        var second = (ObjectNode) blocks.get(1).at("/exercises/0");
        second.put("exerciseId", "14000000-0000-4000-8000-000000000002").put("exerciseName", "Жим штанги лёжа");
        second.putObject("slot").put("id", slotId).put("variant", 1);
        push(athlete, item("program", programId, null, 0, 1, program));

        var rows =
                ok(coach, "program_table", Map.of("programId", programId, "athleteId", athleteId))
                        .at("/days/0/rows");

        assertThat(rows).hasSize(2);
        assertThat(rows.at("/0/exercise").asString()).isEqualTo("Присед со штангой");
        assertThat(rows.at("/0/cells").findValuesAsString("exercise")).containsExactly("Жим штанги лёжа");
        assertThat(rows.at("/0/cells")).hasSize(2);
        assertThat(rows.at("/1/cells")).hasSize(1);
    }

    /** Те же данные со своими id: копия недели или блока внутри одной программы. */
    private static JsonNode freshIds(JsonNode node) {
        if (node instanceof ObjectNode object && object.has("id"))
            object.put("id", UUID.randomUUID().toString());
        node.forEach(McpCoachApiTest::freshIds);
        return node;
    }

    @Test
    void coachEditsOnlyOwnProgramOfAthleteAndCanRevert() throws Exception {
        var athleteProgram =
                ok(coach, "get_program", Map.of("programId", PROGRAM, "week", 0, "athleteId", athleteId));
        var edit =
                Map.of(
                        "kind",
                        "program",
                        "id",
                        PROGRAM,
                        "revision",
                        athleteProgram.get("revision"),
                        "athleteId",
                        athleteId,
                        "operations",
                        List.of(Map.of("op", "replace", "path", "/name", "value", "Чужая")));
        assertThat(error(coach, "preview_document", edit)).as("программа подопечного").isTrue();

        var copy =
                ok(
                        coach,
                        "preview_document",
                        Map.of(
                                "kind",
                                "program",
                                "id",
                                PROGRAM,
                                "revision",
                                athleteProgram.get("revision"),
                                "copy",
                                true,
                                "athleteId",
                                athleteId));
        assertThat(copy.at("/details/athleteName").asString()).isNotBlank();
        var saved = ok(coach, "apply_changes", Map.of("previewId", copy.get("previewId")));
        var copyId = saved.get("id").asString();
        var own = ok(athlete, "get_program", Map.of("programId", copyId, "week", 0));
        assertThat(own.at("/program/status").asString()).isEqualTo("draft");

        var renamed =
                ok(
                        coach,
                        "preview_document",
                        Map.of(
                                "kind",
                                "program",
                                "id",
                                copyId,
                                "revision",
                                own.get("revision"),
                                "athleteId",
                                athleteId,
                                "operations",
                                List.of(
                                        Map.of(
                                                "op",
                                                "replace",
                                                "path",
                                                PATH + "/sets/0/repetitions",
                                                "value",
                                                3))));
        ok(coach, "apply_changes", Map.of("previewId", renamed.get("previewId")));
        var table = ok(coach, "program_table", Map.of("programId", copyId, "athleteId", athleteId));
        assertThat(table.at("/days/0/rows/0/cells/0/plan").asString()).contains("×3");

        var history = ok(coach, "change_history", Map.of());
        var undo =
                ok(coach, "preview_undo", Map.of("actionId", history.get(0).get("actionId")));
        ok(coach, "apply_changes", Map.of("previewId", undo.get("previewId")));
        var restored = ok(coach, "program_table", Map.of("programId", copyId, "athleteId", athleteId));
        assertThat(restored.at("/days/0/rows/0/cells/0/plan").asString()).doesNotContain("×3");
    }

    @Test
    void coachRepliesToAthleteWorkout() throws Exception {
        var reply =
                ok(
                        coach,
                        "preview_comment",
                        Map.of(
                                "workoutId",
                                workoutId,
                                "text",
                                "Фронтальный — хорошо, на следующей неделе вернём обычный",
                                "athleteId",
                                athleteId));
        assertThat(reply.at("/details/athleteName").asString()).isNotBlank();
        // Журнал для сайта и приложения: чья правка и до какого времени её можно подтвердить.
        var pending = dashboard(coach).get("actions").get(0);
        assertThat(pending.get("state").asString()).isEqualTo("pending");
        assertThat(pending.get("athleteId").asString()).isEqualTo(athleteId.toString());
        assertThat(pending.has("expiresAt")).isTrue();
        assertThat(pending.at("/preview/athleteName").asString()).isNotBlank();
        ok(coach, "apply_changes", Map.of("previewId", reply.get("previewId")));
        var saved = dashboard(coach).get("actions").get(0);
        assertThat(saved.get("state").asString()).isEqualTo("saved");
        assertThat(saved.get("athleteId").asString()).isEqualTo(athleteId.toString());
        assertThat(saved.has("preview")).isFalse();
        var forCoach =
                ok(coach, "workout_comments", Map.of("workoutId", workoutId, "athleteId", athleteId));
        assertThat(forCoach.get(0).get("from").asString()).isEqualTo("you");
        var forAthlete = ok(athlete, "workout_comments", Map.of("workoutId", workoutId));
        assertThat(forAthlete.get(0).get("from").asString()).isEqualTo("coach");
        assertThat(forAthlete.get(0).get("text").asString()).startsWith("Фронтальный");
    }

    private void allowChat(String subject) throws Exception {
        mvc.perform(
                        put("/api/v2/mcp")
                                .with(phone(subject))
                                .contentType("application/json")
                                .content(
                                        """
                                        {"enabled":true,"writable":true,"requireApproval":false,"videos":false}
                                        """))
                .andExpect(status().isNoContent());
    }

    private JsonNode dashboard(String subject) throws Exception {
        return json.readTree(
                mvc.perform(get("/api/v2/mcp").with(phone(subject)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    private RequestPostProcessor phone(String subject) {
        return jwt().jwt(
                        j ->
                                j.issuer(ISSUER)
                                        .subject(subject)
                                        .claim("azp", "sizylift-mobile")
                                        .claim("email", subject + "@example.com"));
    }

    private RequestPostProcessor chat(String subject) {
        return jwt().jwt(
                        j ->
                                j.issuer(ISSUER)
                                        .subject(subject)
                                        .claim("azp", McpSecurity.CLIENT)
                                        .claim("email", subject + "@example.com")
                                        .claim("scope", "sizylift.read sizylift.write"));
    }

    private JsonNode ok(String subject, String name, Object args) throws Exception {
        var result = call(subject, name, args);
        assertThat(result.get("isError").asBoolean()).as(name).isFalse();
        return json.readTree(result.at("/content/0/text").asString());
    }

    private boolean error(String subject, String name, Object args) throws Exception {
        return call(subject, name, args).get("isError").asBoolean();
    }

    private JsonNode call(String subject, String name, Object args) throws Exception {
        return rpc(subject, "tools/call", Map.of("name", name, "arguments", args));
    }

    private JsonNode rpc(String subject, String method, Object params) throws Exception {
        var body = Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params);
        var response =
                mvc.perform(
                                post("/mcp")
                                        .with(chat(subject))
                                        .contentType("application/json")
                                        .content(json.writeValueAsBytes(body)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        return json.readTree(response.getContentAsByteArray()).get("result");
    }
}
