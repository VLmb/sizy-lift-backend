package com.sizylift.backend.admin.service;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.sizylift.backend.admin.dto.AdminUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class FoodDirectory {
    private static final int CACHE_SECONDS = 30;
    private final KeycloakDirectory directory;
    private final RestClient http = AdminHttp.client();
    private final String apiUrl;
    private final String token;
    private Instant expires = Instant.MIN;
    private Map<String, Usage> cached;

    public FoodDirectory(@Value("${sizylift.admin.food-keycloak-url:}") String url,
            @Value("${sizylift.admin.food-keycloak-secret:}") String secret,
            @Value("${sizylift.admin.food-url:}") String apiUrl,
            @Value("${sizylift.admin.food-token:}") String token) {
        this.directory = new KeycloakDirectory(url, "sizy-food", "sizy-admin-read", secret);
        this.apiUrl = apiUrl;
        this.token = token;
    }

    public List<AdminUser> users() {
        var people = directory.users();
        var usage = usage();
        return people.stream().map(person -> user(person, usage.get(person.id()))).toList();
    }

    private synchronized Map<String, Usage> usage() {
        if (Instant.now().isBefore(expires)) return cached;
        if (apiUrl.isBlank() || token.isBlank()) throw new KeycloakDirectory.Unavailable();
        try {
            var rows = http.get().uri(apiUrl + "/internal/admin/usage")
                    .headers(headers -> headers.setBearerAuth(token)).retrieve().body(Usage[].class);
            cached = Arrays.stream(rows).collect(Collectors.toUnmodifiableMap(Usage::subject, Function.identity()));
            expires = Instant.now().plusSeconds(CACHE_SECONDS);
            return cached;
        } catch (RuntimeException exception) {
            throw new KeycloakDirectory.Unavailable();
        }
    }

    private static AdminUser user(KeycloakDirectory.Person person, Usage data) {
        var food = data == null ? null : new AdminUser.Food(data.entries(), data.days(), data.products(),
                data.pending(), data.canRead(), data.canWrite(), data.autoApprove());
        return new AdminUser(person.id(), null, person.name(), person.email(), person.emailVerified(),
                person.registeredAt(), person.state(), false, data == null ? null : data.firstSeenAt(),
                data == null ? null : data.lastSeenAt(), 0, 0, 0, false, null, 0, food);
    }

    private record Usage(String subject, Instant firstSeenAt, Instant lastSeenAt,
            long entries, long days, long products, long pending, boolean canRead, boolean canWrite, boolean autoApprove) {}
}
