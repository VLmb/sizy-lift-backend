package com.sizylift.backend.admin;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.sizylift.backend.PostgresIntegrationTest;
import com.sizylift.backend.admin.service.KeycloakDirectory;
import com.sizylift.backend.admin.service.FoodDirectory;
import com.sizylift.backend.admin.dto.AdminUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AdminApiTest extends PostgresIntegrationTest {
    private static final String ISSUER = "http://keycloak.test/realms/sizylift";
    private static final String ROOT = "/api/v2/admin";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean KeycloakDirectory directory;
    @MockitoBean FoodDirectory foodDirectory;

    @Test
    void publicFunnelCountsUniqueVisitorsAndIgnoresRetries() throws Exception {
        var visitor = UUID.randomUUID();
        var date = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Moscow"));
        var today = date.toString();
        jdbc.update("""
                INSERT INTO sizylift.funnel_event (id, visitor, device, event, source, campaign, content, occurred_at)
                VALUES (?, ?, 'IOS', 'VIEW', 'vk', 'test', 'clip', now() - interval '1 day')
                """, UUID.randomUUID(), visitor);
        for (var event : List.of("VIEW", "GUIDE", "GUIDE_VIEW", "DIARY", "DIARY", "PLAY", "EXIT")) {
            var body = """
                    {"id":"%s","visitor":"%s","event":"%s","device":"IOS","source":"vk",
                     "campaign":"test","content":"clip","second":%s}
                    """.formatted(UUID.randomUUID(), visitor, event, event.equals("EXIT") ? "11" : "null");
            for (int attempt = 0; attempt < 2; attempt++) {
                mvc.perform(post("/api/v2/funnel").contentType("application/json").content(body))
                        .andExpect(status().isNoContent());
            }
        }
        mvc.perform(post("/api/v2/funnel").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/funnel").with(admin()).param("from", today).param("to", today)
                        .param("source", "vk").param("device", "IOS"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].visitors").value(1))
                .andExpect(jsonPath("$[0].views").value(2)).andExpect(jsonPath("$[0].opened").value(1))
                .andExpect(jsonPath("$[0].diary").value(2)).andExpect(jsonPath("$[0].converted").value(1))
                .andExpect(jsonPath("$[0].last_second").value(11))
                .andExpect(jsonPath("$[1].current_period").value(false))
                .andExpect(jsonPath("$[1].converted").value(0))
                .andExpect(jsonPath("$[2].device").value("IOS"))
                .andExpect(jsonPath("$[3].day").value(today))
                .andExpect(jsonPath("$[4].content").value("clip"));
        mvc.perform(get(ROOT + "/funnel").with(admin()).param("from", today).param("to", today)
                        .param("campaign", "other"))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(get(ROOT + "/funnel").with(admin()).param("from", today).param("to", date.minusDays(1).toString()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void everyAdministrativeReadRejectsOrdinaryUsersAndRolesFromAnotherClient() throws Exception {
        for (var path : List.of("/funnel", "/access", "/overview", "/users", "/users/id", "/metrics", "/containers", "/containers/id/logs",
                "/food/users", "/food/users/id", "/food/metrics", "/food/overview", "/food/containers", "/food/containers/id/logs")) {
            mvc.perform(get(ROOT + path).with(jwt())).andExpect(status().isForbidden());
            mvc.perform(get(ROOT + path).with(jwt().jwt(token -> token.claim("azp", "sizylift-web")
                    .claim("realm_access", Map.of("roles", List.of("sizy-admin")))))).andExpect(status().isForbidden());
            mvc.perform(get(ROOT + path).with(jwt().jwt(token -> token.claim("azp", "sizy-admin")
                    .claim("roles", List.of("sizy-admin"))))).andExpect(status().isForbidden());
        }
    }

    @Test
    void joinsIdentityByIssuerAndSubjectAndPaginatesAfterFiltering() throws Exception {
        var subject = UUID.randomUUID().toString();
        var unopened = UUID.randomUUID().toString();
        var account = UUID.randomUUID();
        jdbc.update("INSERT INTO sizylift.user_account (id, issuer, subject, email, coach_enabled) VALUES (?, ?, ?, ?, true)",
                account, ISSUER, subject, "old-contact@example.test");
        // Одинаковый sub другого issuer не должен попасть в административную карточку.
        jdbc.update("INSERT INTO sizylift.user_account (issuer, subject, email) VALUES (?, ?, ?)",
                "http://foreign.test/realms/other", subject, "foreign@example.test");
        when(directory.users()).thenReturn(List.of(
                new KeycloakDirectory.Person(subject, "Тренер", "current@example.test", true, Instant.now(), "active"),
                new KeycloakDirectory.Person(unopened, "Новый", "new@example.test", false, Instant.now(), "pending")));

        mvc.perform(get(ROOT + "/users").param("coach", "true").param("size", "1").with(admin()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].accountId").value(account.toString()))
                .andExpect(jsonPath("$.items[0].email").value("current@example.test"))
                .andExpect(jsonPath("$.items[0].lastSeenAt").isEmpty());
        mvc.perform(get(ROOT + "/users/" + unopened).with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accountId").isEmpty())
                .andExpect(jsonPath("$.firstSeenAt").isEmpty()).andExpect(jsonPath("$.state").value("pending"));
        mvc.perform(get(ROOT + "/overview").with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.registered").value(2)).andExpect(jsonPath("$.started").value(1));
        mvc.perform(get(ROOT + "/users").param("state", "pending").param("page", "1").param("size", "1").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void rejectsInvalidBoundsAndNeverAcceptsArbitraryPromqlOrDockerPaths() throws Exception {
        for (var parameter : List.of("size", "page")) {
            mvc.perform(get(ROOT + "/users").param(parameter, "-1").with(admin())).andExpect(status().isBadRequest());
        }
        mvc.perform(get(ROOT + "/users").param("sort", "email; DROP TABLE").with(admin())).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/metrics").param("period", "100d").with(admin())).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/metrics").param("period", "7d").with(admin())).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/containers/not-a-container/logs").with(admin())).andExpect(status().isBadRequest());
        mvc.perform(post(ROOT + "/users").with(admin())).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void separatesFoodUsersEvenWithIdenticalSubject() throws Exception {
        when(directory.users()).thenReturn(List.of(
                new KeycloakDirectory.Person("shared", "Lift", "", true, Instant.now(), "active")));
        var stats = new AdminUser.Food(12, 3, 1, 2, true, false, false);
        when(foodDirectory.users()).thenReturn(List.of(new AdminUser("shared", null, "Food", "", true,
                Instant.now(), "active", false, null, Instant.now(), 0, 0, 0, false, null, 0, stats)));
        mvc.perform(get(ROOT + "/food/users/shared").with(admin())).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.name").value("Food")).andExpect(jsonPath("$.food.days").value(3));
        mvc.perform(get(ROOT + "/users/shared").with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Lift")).andExpect(jsonPath("$.food").isEmpty());
        mvc.perform(get(ROOT + "/food/overview").with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.started").value(1)).andExpect(jsonPath("$.activeLastWeek").value(1))
                .andExpect(jsonPath("$.records").value(12));
        mvc.perform(get(ROOT + "/food/users").param("coach","true").with(admin())).andExpect(status().isBadRequest());
        mvc.perform(post(ROOT + "/food/users/shared/sample-data").with(admin())).andExpect(status().isNotFound());
    }

    @Test
    void activityBelongsToCallerAndIsNotAnAccountContactUpdate() throws Exception {
        var subject = UUID.randomUUID().toString();
        var caller = jwt().jwt(token -> token.issuer(ISSUER).subject(subject).claim("email", "activity@example.test"));
        mvc.perform(get("/api/v1/me").with(caller)).andExpect(status().isOk());
        var first = jdbc.queryForMap("SELECT last_seen_at, updated_at FROM sizylift.user_account WHERE issuer = ? AND subject = ?", ISSUER, subject);
        assertThat(first.get("last_seen_at")).isNotNull();
        mvc.perform(get("/api/v1/me").with(caller)).andExpect(status().isOk());
        assertThat(jdbc.queryForMap("SELECT last_seen_at, updated_at FROM sizylift.user_account WHERE issuer = ? AND subject = ?", ISSUER, subject)).isEqualTo(first);
    }

    private static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor admin() {
        return jwt().jwt(token -> token.issuer(ISSUER).subject("admin-owner").claim("azp", "sizy-admin")
                .claim("realm_access", Map.of("roles", List.of("sizy-admin"))));
    }
}
