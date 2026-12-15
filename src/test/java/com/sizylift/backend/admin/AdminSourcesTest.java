package com.sizylift.backend.admin;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.sizylift.backend.admin.service.AdminMetricsService;
import com.sizylift.backend.admin.service.KeycloakDirectory;
import com.sizylift.backend.admin.service.FoodDirectory;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminSourcesTest {
    @Test
    void readsAllKeycloakPagesAndCachesWithoutLeakingServiceCredentials() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var paths = new ArrayList<String>();
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().toString());
            var body = exchange.getRequestURI().getPath().endsWith("/token") ? "{\"access_token\":\"internal-only\"}"
                    : exchange.getRequestURI().getQuery().contains("first=0") ? people(100) : people(1);
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var directory = new KeycloakDirectory("http://127.0.0.1:" + server.getAddress().getPort(),
                    "https://auth.test/realms/sizylift", "reader", "server-only");
            assertThat(directory.users()).hasSize(101);
            assertThat(directory.users()).hasSize(101);
            assertThat(paths).hasSize(3);
            assertThat(paths.toString()).doesNotContain("server-only", "internal-only");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void joinsFoodUsageOnlyToItsOwnDirectoryAndHidesLiftMetrics() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            var auth = exchange.getRequestHeaders().getFirst("Authorization");
            var body = switch (path) {
                case "/auth/realms/sizy-food/protocol/openid-connect/token" -> "{\"access_token\":\"reader\"}";
                case "/auth/admin/realms/sizy-food/users" -> "Bearer reader".equals(auth) ? people(1) : "";
                case "/internal/admin/usage" -> "Bearer food-key".equals(auth)
                        ? """
                        [{"subject":"identity","entries":7,"lastSeenAt":"2026-12-10T12:00:00Z","firstSeenAt":null,
                          "days":1,"products":1,"pending":0,"canRead":true,"canWrite":false,"autoApprove":false},
                         {"subject":"other","entries":33,"lastSeenAt":null,"firstSeenAt":null,
                          "days":3,"products":0,"pending":0,"canRead":false,"canWrite":false,"autoApprove":false}]
                        """ : "";
                default -> "";
            };
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var url = "http://127.0.0.1:" + server.getAddress().getPort();
            var directory = new FoodDirectory(url + "/auth", "secret", url, "food-key");
            var users = directory.users();
            assertThat(users).hasSize(1);
            assertThat(users.getFirst().food().entries()).isEqualTo(7);
            assertThat(users.getFirst().lastSeenAt()).isNotNull();
            assertThat(new AdminMetricsService("").metrics(true, "1h", false).series())
                    .extracting(AdminMetricsService.Series::id).contains("cpu").doesNotContain("requests", "appSampleTime");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void missingTelemetryIsExplicitAndOnlyKnownPeriodsAreAllowed() {
        var metrics = new AdminMetricsService("");
        assertThat(metrics.metrics("1h").series()).allSatisfy(series -> {
            assertThat(series.state()).isEqualTo("unavailable");
            assertThat(series.points()).isEmpty();
        });
        assertThatThrownBy(() -> metrics.metrics("1y")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void detailHasSeparateCacheAndBoundedResolution() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var steps = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            for (var field : exchange.getRequestURI().getQuery().split("&")) {
                if (field.startsWith("step=")) steps.add(field.substring(5));
            }
            var bytes = "{\"status\":\"success\",\"data\":{\"result\":[]}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var metrics = new AdminMetricsService("http://127.0.0.1:" + server.getAddress().getPort());
            metrics.metrics("24h");
            var initialCalls = calls.get();
            metrics.metrics("24h");
            assertThat(calls.get()).isEqualTo(initialCalls);
            metrics.metrics("24h", true);
            assertThat(calls.get()).isGreaterThan(initialCalls);
            metrics.metrics("15m", true);
            assertThat(steps).containsExactlyInAnyOrder("720", "144", "30");
        } finally {
            server.stop(0);
        }
    }

    private static String people(int count) {
        var person = "{\"id\":\"identity\",\"firstName\":\"Test\",\"emailVerified\":false,\"enabled\":true,\"createdTimestamp\":1}";
        return "[" + String.join(",", Collections.nCopies(count, person)) + "]";
    }
}
