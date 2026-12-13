package com.sizylift.backend.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sizylift.backend.PostgresIntegrationTest;
import com.sizylift.backend.security.McpSecurity;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

@SpringBootTest(properties = "sizylift.mcp.resource=https://api.test/mcp")
@AutoConfigureMockMvc
class McpApiTest extends PostgresIntegrationTest {
    private static final String METADATA = "/.well-known/oauth-protected-resource/mcp";
    private static final String EXERCISE = "14000000-0000-4000-8000-000000000001";
    private static final String SESSION =
            """
            {"title":"Присед","date":"2026-10-10","exercises":[{"exerciseId":"%s",
             "sets":[{"weightGrams":90000,"repetitions":5}]}]}
            """
                    .formatted(EXERCISE);
    private final String user = UUID.randomUUID().toString();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private RequestPostProcessor token(String sub, boolean write) {
        return jwt().jwt(
                        j ->
                                j.issuer("http://keycloak.test/realms/sizylift")
                                        .subject(sub)
                                        .claim("azp", McpSecurity.CLIENT)
                                        .claim("email", sub + "@example.org")
                                        .claim(
                                                "scope",
                                                write
                                                        ? "sizylift.read sizylift.write"
                                                        : "sizylift.read"));
    }

    @Test
    void discoveryAndIsolation() throws Exception {
        mvc.perform(get(METADATA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource").value("https://api.test/mcp"));
        mvc.perform(post("/mcp"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString(METADATA)));
        mvc.perform(get("/api/v2/web/programs").with(token(user, true)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/mcp").with(jwt())).andExpect(status().isForbidden());
        assertThat(rpc(user, false, "initialize", Map.of()).has("capabilities")).isTrue();
        assertThat(rpc(user, false, "tools/list", Map.of()).toString())
                .doesNotContain("apply_changes");
        assertThat(call(user, false, "preview_program", program()).get("isError").asBoolean())
                .isTrue();
        assertThat(
                        call(user, true, "list_programs", Map.of("ownerId", user))
                                .get("isError")
                                .asBoolean())
                .isTrue();
    }

    @Test
    void previewBelongsToCallerAndCannotOverwriteNewerRevision() throws Exception {
        allowChat();
        var key = ok("preview_program", program()).get("previewId").asString();
        var apply = Map.of("previewId", key);
        assertThat(ok("list_programs", Map.of()).size()).isZero();
        var other = UUID.randomUUID().toString();
        assertThat(call(other, true, "apply_changes", apply).get("isError").asBoolean()).isTrue();
        assertThat(call(user, false, "apply_changes", apply).get("isError").asBoolean()).isTrue();
        var id = ok("apply_changes", apply).get("id").asString();
        assertThat(call(user, true, "apply_changes", apply).get("isError").asBoolean()).isTrue();
        var read = Map.of("programId", id, "week", 1);
        assertThat(call(other, true, "get_program", read).get("isError").asBoolean()).isTrue();
        var plan = ok("get_program", read);
        var set = plan.findValue("sets").get(0);
        var edits =
                Map.of(
                        "programId",
                        id,
                        "revision",
                        plan.get("revision"),
                        "changes",
                        java.util.List.of(
                                Map.of(
                                        "setId",
                                        set.get("id"),
                                        "weightGrams",
                                        95000,
                                        "repetitions",
                                        4)));
        var first = ok("preview_set_changes", edits).get("previewId");
        var second = ok("preview_set_changes", edits).get("previewId");
        ok("apply_changes", Map.of("previewId", first));
        assertThat(
                        call(user, true, "apply_changes", Map.of("previewId", second))
                                .get("isError")
                                .asBoolean())
                .isTrue();
        assertThat(ok("get_program", read).findValue("targetWeightGrams").asInt()).isEqualTo(95000);
    }

    @Test
    void completedSetsAreIncludedInProgress() throws Exception {
        allowChat();
        var draft =
                ok(
                        "preview_workout",
                        Map.of(
                                "session",
                                json.readTree(SESSION),
                                "quality",
                                "great",
                                "startedAt",
                                "2026-10-10T10:00:00Z",
                                "completedAt",
                                "2026-10-10T11:00:00Z"));
        var result = ok("apply_changes", Map.of("previewId", draft.get("previewId")));
        assertThat(ok("get_workout", Map.of("workoutId", result.get("id"))).toString())
                .doesNotContain("actualComment");
        assertThat(
                        ok("exercise_progress", Map.of("exerciseId", EXERCISE, "offset", 0))
                                .get(0)
                                .get("volumeKg")
                                .asInt())
                .isEqualTo(450);
    }

    private RequestPostProcessor phone(String owner) {
        return jwt().jwt(
                        j ->
                                j.issuer("http://keycloak.test/realms/sizylift")
                                        .subject(owner)
                                        .claim("azp", "sizylift-mobile")
                                        .claim("email", owner + "@example.org"));
    }

    private void allowChat() throws Exception {
        mvc.perform(
                        put("/api/v2/mcp")
                                .with(phone(user))
                                .contentType("application/json")
                                .content(
                                        """
                                        {"enabled":true,"writable":true,"requireApproval":false,"videos":false}
                                        """))
                .andExpect(status().isNoContent());
    }

    private JsonNode apply(JsonNode draft) throws Exception {
        return ok("apply_changes", Map.of("previewId", draft.get("previewId")));
    }

    @Test
    void phoneApprovesAndCanRevertAndDisable() throws Exception {
        var preview =
                ok(
                        "preview_memory",
                        Map.of("kind", "measurement", "date", "2026-10-10", "weightGrams", 82000));
        var key = preview.get("previewId").asString();
        assertThat(apply(preview).get("saved").asBoolean()).isFalse();
        String url = "/api/v2/mcp/" + key + "/approve";
        mvc.perform(post(url).with(token(user, true))).andExpect(status().isForbidden());
        mvc.perform(post(url).with(phone(UUID.randomUUID().toString())))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v2/mcp").with(phone(user)))
                .andExpect(jsonPath("$.actions[0].state").value("pending"));
        mvc.perform(post(url).with(phone(user))).andExpect(status().isOk());
        assertThat(
                        ok("coaching_context", Map.of("kind", "measurement"))
                                .at("/0/payload/weightGrams")
                                .asInt())
                .isEqualTo(82000);
        var undo = ok("preview_undo", Map.of("actionId", key));
        mvc.perform(
                        post("/api/v2/mcp/" + undo.get("previewId").asString() + "/approve")
                                .with(phone(user)))
                .andExpect(status().isOk());
        assertThat(ok("coaching_context", Map.of("kind", "measurement")).isEmpty()).isTrue();
        mvc.perform(
                        put("/api/v2/mcp")
                                .with(phone(user))
                                .contentType("application/json")
                                .content(
                                        """
                                        {"enabled":false,"writable":false,"requireApproval":true,"videos":false}
                                        """))
                .andExpect(status().isNoContent());
        assertThat(call(user, true, "list_programs", Map.of()).get("isError").asBoolean()).isTrue();
    }

    @Test
    void editCopyAndRevertPlan() throws Exception {
        allowChat();
        var plan = apply(ok("preview_program", program()));
        var path = "/cycles/0/weeks/0/workouts/0/blocks/0/exercises/0/sets/-";
        var update =
                ok(
                        "preview_document",
                        Map.of(
                                "kind",
                                "program",
                                "id",
                                plan.get("id"),
                                "revision",
                                plan.get("revision"),
                                "operations",
                                java.util.List.of(
                                        Map.of(
                                                "op",
                                                "add",
                                                "path",
                                                path,
                                                "value",
                                                Map.of(
                                                        "repetitions",
                                                        5,
                                                        "repetitionsMax",
                                                        7,
                                                        "targetPercentOneRmTenths",
                                                        750,
                                                        "targetRpeTenths",
                                                        85,
                                                        "restMs",
                                                        60000)))));
        var edited = apply(update);
        var read = Map.of("programId", plan.get("id"), "week", 1);
        assertThat(ok("get_program", read).findValue("sets").size()).isEqualTo(2);
        apply(
                ok(
                        "preview_document",
                        Map.of(
                                "kind",
                                "program",
                                "id",
                                plan.get("id"),
                                "revision",
                                edited.get("revision"),
                                "copy",
                                true)));
        assertThat(ok("list_programs", Map.of()).size()).isEqualTo(2);
        apply(ok("preview_undo", Map.of("actionId", update.get("previewId"))));
        assertThat(ok("get_program", read).findValue("sets").size()).isEqualTo(1);
    }

    @Test
    void liveSessionAndAnalytics() throws Exception {
        allowChat();
        var doc =
                json.readTree(
                        """
                        {"workoutDate":"2026-10-10","startedAt":"2026-10-10T09:00:00Z",
                         "blocks":[{"blockType":"single","exercises":[{"exerciseId":"%s",
                         "sets":[{"repetitions":10,"weightGrams":20000,"setType":"warmup"},
                                 {"repetitions":5,"weightGrams":100000,"rpeTenths":85}]}]}]}
                        """
                                .formatted(EXERCISE));
        var live = apply(ok("preview_document", Map.of("document", doc, "kind", "live")));
        assertThat(ok("coaching_context", Map.of("kind", "live")).size()).isOne();
        var args =
                Map.of(
                        "id",
                        live.get("id"),
                        "revision",
                        live.get("revision"),
                        "quality",
                        "great",
                        "completedAt",
                        "2026-10-10T10:00:00Z");
        apply(ok("preview_finish_live", args));
        assertThat(ok("coaching_context", Map.of("kind", "live")).size()).isZero();
        for (String group :
                java.util.List.of(
                        "week",
                        "month",
                        "day",
                        "exercise",
                        "reps",
                        "muscle",
                        "sets",
                        "total",
                        "program",
                        "workout")) {
            var report =
                    ok(
                            "training_analysis",
                            Map.of(
                                    "from",
                                    "2026-10-01",
                                    "to",
                                    "2026-10-31",
                                    "groupBy",
                                    group,
                                    "compareFrom",
                                    "2026-09-01",
                                    "compareTo",
                                    "2026-09-30"));
            assertThat(report.at("/first/volumeKg").asDouble()).isEqualTo(500);
            assertThat(report.at("/first/avgRpe").asDouble()).isEqualTo(8.5);
            assertThat(report.at("/second/sets").asInt()).isZero();
        }
        for (String group : java.util.List.of("adherence", "plan"))
            ok(
                    "training_analysis",
                    Map.of("from", "2026-10-01", "to", "2026-10-31", "groupBy", group));
    }

    @Test
    void linkedWorkoutUsesFrozenPlanAndCanBeCorrected() throws Exception {
        allowChat();
        var draft = apply(ok("preview_program", program()));
        apply(
                ok(
                        "preview_document",
                        Map.of(
                                "kind",
                                "program",
                                "id",
                                draft.get("id"),
                                "revision",
                                draft.get("revision"),
                                "operations",
                                java.util.List.of(
                                        Map.of(
                                                "op", "replace", "path", "/status", "value",
                                                "active")))));
        var plan = ok("get_program", Map.of("programId", draft.get("id"), "week", 1));
        var session = plan.findValue("workouts").get(0);
        var plannedId = session.get("id").asString();
        var setId = session.findValue("sets").get(0).get("id").asString();
        var workout =
                json.readTree(
                        """
                        {"workoutDate":"2026-10-10","startedAt":"2026-10-10T09:00:00Z","completedAt":"2026-10-10T10:00:00Z",
                         "plannedWorkoutId":"%s","quality":"great",
                         "blocks":[{"blockType":"single","exercises":[{"exerciseId":"%s",
                         "sets":[{"repetitions":4,"weightGrams":90000,"sourcePlannedSetId":"%s"}]}]}]}
                        """
                                .formatted(plannedId, EXERCISE, setId));
        var saved = apply(ok("preview_document", Map.of("kind", "workout", "document", workout)));
        var query =
                Map.of(
                        "from",
                        "2026-10-01",
                        "to",
                        "2026-10-31",
                        "programId",
                        draft.get("id"),
                        "groupBy",
                        "plan");
        assertThat(ok("training_analysis", query).get("belowTarget").asInt()).isOne();
        apply(
                ok(
                        "preview_document",
                        Map.of(
                                "kind",
                                "workout",
                                "id",
                                saved.get("id"),
                                "revision",
                                saved.get("revision"),
                                "operations",
                                java.util.List.of(
                                        Map.of(
                                                "op",
                                                "replace",
                                                "path",
                                                "/blocks/0/exercises/0/sets/0/repetitions",
                                                "value",
                                                5)))));
        assertThat(ok("training_analysis", query).get("belowTarget").asInt()).isZero();
        assertThat(
                        ok(
                                        "training_analysis",
                                        Map.of(
                                                "from",
                                                "2026-10-01",
                                                "to",
                                                "2026-10-31",
                                                "groupBy",
                                                "adherence"))
                                .get("completed")
                                .asInt())
                .isOne();
        assertThat(
                        rpc(
                                        user,
                                        false,
                                        "resources/read",
                                        Map.of("uri", "ui://sizy-lift/progress.html"))
                                .at("/contents/0/text")
                                .asString())
                .contains("ui/notifications/tool-result");
    }

    @Test
    void addCustomExerciseAndSearch() throws Exception {
        allowChat();
        var exercise =
                Map.of(
                        "name",
                        "Test MCP curl",
                        "resultType",
                        "weight_reps",
                        "muscles",
                        java.util.List.of(),
                        "equipmentIds",
                        java.util.List.of());
        apply(ok("preview_document", Map.of("kind", "exercise", "document", exercise)));
        assertThat(ok("search_exercises", Map.of("query", "Test MCP curl")).size()).isOne();
        assertThat(call(user, true, "my_videos", Map.of("kind", "set")).get("isError").asBoolean())
                .isTrue();
    }

    private Object program() {
        return Map.of("name", "Сила", "sessions", java.util.List.of(json.readTree(SESSION)));
    }

    private JsonNode ok(String name, Object args) throws Exception {
        var result = call(user, true, name, args);
        assertThat(result.get("isError").asBoolean()).as(name).isFalse();
        return json.readTree(result.at("/content/0/text").asString());
    }

    private JsonNode call(String sub, boolean write, String name, Object args) throws Exception {
        return rpc(sub, write, "tools/call", Map.of("name", name, "arguments", args));
    }

    private JsonNode rpc(String sub, boolean write, String method, Object params) throws Exception {
        var body = Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params);
        var response =
                mvc.perform(
                                post("/mcp")
                                        .with(token(sub, write))
                                        .contentType("application/json")
                                        .content(json.writeValueAsBytes(body)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        return json.readTree(response.getContentAsByteArray()).get("result");
    }
}
