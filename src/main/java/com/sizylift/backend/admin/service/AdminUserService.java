package com.sizylift.backend.admin.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.sizylift.backend.admin.dto.AdminUser;
import com.sizylift.backend.admin.repository.AdminUserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AdminUserService {
    private static final Set<String> STATES = Set.of("all", "active", "pending", "disabled");
    private static final Set<String> COACHES = Set.of("all", "true", "false");
    private final KeycloakDirectory directory;
    private final AdminUserRepository accounts;
    private final String issuer;
    private final FoodDirectory foodDirectory;

    public AdminUserService(KeycloakDirectory directory, AdminUserRepository accounts, FoodDirectory foodDirectory,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
        this.directory = directory;
        this.accounts = accounts;
        this.issuer = issuer;
        this.foodDirectory = foodDirectory;
    }

    public Page users(boolean food, String search, String state, String coach, String sort, int page, int size) {
        if (!STATES.contains(state) || !COACHES.contains(coach) || (food && !coach.equals("all")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var comparator = order(sort);
        var term = search.strip().toLowerCase(Locale.ROOT);
        var rows = all(food).stream()
                .filter(user -> (user.name() + " " + user.email()).toLowerCase(Locale.ROOT).contains(term))
                .filter(user -> state.equals("all") || state.equals(user.state()))
                .filter(user -> coach.equals("all") || Boolean.parseBoolean(coach) == user.coachEnabled())
                .sorted(comparator).toList();
        return new Page(rows.stream().skip((long) page * size).limit(size).toList(), rows.size(), page, size);
    }

    public AdminUser user(String id) {
        return user(false, id);
    }

    public AdminUser user(boolean food, String id) {
        return all(food).stream().filter(user -> user.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public Overview overview(boolean food) {
        var users = all(food);
        var week = Instant.now().minus(7, ChronoUnit.DAYS);
        return new Overview(users.size(), users.stream()
                .filter(user -> user.registeredAt() != null && !user.registeredAt().isBefore(week)).count(),
                users.stream().filter(user -> user.accountId() != null || user.food() != null).count(),
                users.stream().filter(user -> user.lastSeenAt() != null && !user.lastSeenAt().isBefore(week)).count(),
                users.stream().filter(user -> user.state().equals("pending")).count(),
                users.stream().filter(user -> user.state().equals("disabled")).count(),
                users.stream().mapToLong(user -> user.food() == null ? user.workouts() : user.food().entries()).sum());
    }

    private List<AdminUser> all(boolean food) {
        if (food) return foodDirectory.users();
        var people = directory.users();
        var summaries = accounts.summaries(issuer);
        return people.stream().map(person -> {
            var account = summaries.get(person.id());
            return new AdminUser(person.id(), account == null ? null : account.id(), person.name(), person.email(),
                    person.emailVerified(), person.registeredAt(), person.state(), account != null && account.coach(),
                    account == null ? null : account.firstSeen(), account == null ? null : account.lastSeen(),
                    account == null ? 0 : account.workouts(), account == null ? 0 : account.programs(),
                    account == null ? 0 : account.athletes(), account != null && account.hasCoach(),
                    account == null ? null : account.lastWorkoutAt(), account == null ? 0 : account.recent(), null);
        }).toList();
    }

    private static Comparator<AdminUser> order(String sort) {
        Comparator<AdminUser> comparator = switch (sort) {
            case "registered" -> Comparator.comparing(AdminUser::registeredAt, Comparator.nullsLast(Comparator.reverseOrder()));
            case "activity" -> Comparator.comparing(AdminUser::lastSeenAt, Comparator.nullsLast(Comparator.reverseOrder()));
            case "name" -> Comparator.comparing(AdminUser::name, String.CASE_INSENSITIVE_ORDER);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        };
        return comparator.thenComparing(AdminUser::id);
    }

    public record Page(List<AdminUser> items, long total, int page, int size) {
    }

    public record Overview(long registered, long newLastWeek, long started, long activeLastWeek,
            long pending, long disabled, long records) {
    }
}
