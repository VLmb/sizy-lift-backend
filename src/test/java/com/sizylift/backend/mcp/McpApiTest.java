package com.sizylift.backend.mcp;

import com.sizylift.backend.PostgresIntegrationTest;
import com.sizylift.backend.security.McpSecurity;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "sizylift.mcp.resource=https://api.test/mcp")
@AutoConfigureMockMvc
class McpApiTest extends PostgresIntegrationTest {
    private static final String METADATA = "/.well-known/oauth-protected-resource/mcp";
    private static final String EXERCISE = "14000000-0000-4000-8000-000000000001";
    private static final String SESSION = """
            {"title":"Присед","date":"2026-10-10","exercises":[{"exerciseId":"%s",
             "sets":[{"weightGrams":90000,"repetitions":5}]}]}
            """.formatted(EXERCISE);
    private final String user = UUID.randomUUID().toString();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private RequestPostProcessor token(String sub, boolean write) {
        return jwt().jwt(j -> j.issuer("http://keycloak.test/realms/sizylift").subject(sub)
                .claim("azp", McpSecurity.CLIENT).claim("email", sub + "@example.org")
                .claim("scope", write ? "sizylift.read sizylift.write" : "sizylift.read"));
    }

    @Test
    void discoveryAndIsolation() throws Exception {
        mvc.perform(get(METADATA)).andExpect(status().isOk()).andExpect(jsonPath("$.resource").value("https://api.test/mcp"));
        mvc.perform(post("/mcp")).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString(METADATA)));
        mvc.perform(get("/api/v2/web/programs").with(token(user, true))).andExpect(status().isForbidden());
        mvc.perform(post("/mcp").with(jwt())).andExpect(status().isForbidden());
        assertThat(rpc(user, false, "initialize", Map.of()).has("capabilities")).isTrue();
        assertThat(rpc(user, false, "tools/list", Map.of()).toString()).doesNotContain("apply_changes");
        assertThat(call(user, false, "preview_program", program()).get("isError").asBoolean()).isTrue();
        assertThat(call(user, true, "list_programs", Map.of("ownerId", user)).get("isError").asBoolean()).isTrue();
    }

    @Test
    void previewBelongsToCallerAndCannotOverwriteNewerRevision() throws Exception {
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
        var edits = Map.of("programId", id, "revision", plan.get("revision"), "changes", java.util.List.of(
                Map.of("setId", set.get("id"), "weightGrams", 95000, "repetitions", 4)));
        var first = ok("preview_set_changes", edits).get("previewId");
        var second = ok("preview_set_changes", edits).get("previewId");
        ok("apply_changes", Map.of("previewId", first));
        assertThat(call(user, true, "apply_changes", Map.of("previewId", second)).get("isError").asBoolean()).isTrue();
        assertThat(ok("get_program", read).findValue("targetWeightGrams").asInt()).isEqualTo(95000);
    }

    @Test
    void completedSetsAreIncludedInProgress() throws Exception {
        var draft = ok("preview_workout", Map.of("session", json.readTree(SESSION), "quality", "great",
                "startedAt", "2026-10-10T10:00:00Z", "completedAt", "2026-10-10T11:00:00Z"));
        var result = ok("apply_changes", Map.of("previewId", draft.get("previewId")));
        assertThat(ok("get_workout", Map.of("workoutId", result.get("id"))).toString()).doesNotContain("actualComment");
        assertThat(ok("exercise_progress", Map.of("exerciseId", EXERCISE, "offset", 0))
                .get(0).get("volumeKg").asInt()).isEqualTo(450);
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
        var response = mvc.perform(post("/mcp").with(token(sub, write)).contentType("application/json")
                .content(json.writeValueAsBytes(body))).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("result");
    }
}
