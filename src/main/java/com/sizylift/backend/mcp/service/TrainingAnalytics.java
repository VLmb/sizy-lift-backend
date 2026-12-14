package com.sizylift.backend.mcp.service;

import com.sizylift.backend.mcp.repository.TrainingRepository;
import com.sizylift.backend.mcp.repository.TrainingRepository.Row;
import com.sizylift.backend.web.dto.WebDtos.PlannedSummary;
import com.sizylift.backend.web.service.WebReadService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class TrainingAnalytics {
    private static final int PAGE = 80;
    private static final int MAX_DAYS = 3660;
    private static final double[] GENERAL = {1, 2, 3.28, 4.94, 7.15, 9.75, 12.37, 14.8};
    private static final double[] BENCH = {1, 2, 2.59, 4.11, 6.23, 8.82, 11.51, 14.08};
    private static final double[] INTENSITY = {1, .97, .95, .9, .85, .8, .75, .7};
    private final TrainingRepository repository;
    private final WebReadService reads;
    private final Clock clock;

    TrainingAnalytics(TrainingRepository repository, WebReadService reads, Clock clock) {
        this.repository = repository;
        this.reads = reads;
        this.clock = clock;
    }

    public Object query(UUID user, JsonNode args) {
        if (args.has("compareFrom") != args.has("compareTo")) throw new IllegalArgumentException();
        var from = date(args, "from");
        var to = date(args, "to");
        var program = optionalId(args, "programId");
        var first = report(user, args, from, to, program);
        if (!args.has("compareFrom") && !args.has("compareProgramId")) return first;
        var second =
                report(
                        user,
                        args,
                        args.has("compareFrom") ? date(args, "compareFrom") : from,
                        args.has("compareTo") ? date(args, "compareTo") : to,
                        args.has("compareProgramId")
                                ? optionalId(args, "compareProgramId")
                                : program);
        return Map.of("first", first, "second", second);
    }

    private Object report(UUID user, JsonNode args, LocalDate from, LocalDate to, UUID program) {
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days < 1 || days > MAX_DAYS) throw new IllegalArgumentException();
        String group = args.get("groupBy").asString();
        int offset = args.path("offset").asInt(0);
        if (group.equals("adherence")) return adherence(user, from, to, program, offset);
        if (group.equals("plan")) return targets(user, from, to, program, offset);
        var exercise = optionalId(args, "exerciseId");
        var rows =
                repository.sets(user, from, to).stream()
                        .filter(r -> program == null || program.equals(r.program()))
                        .filter(r -> exercise == null || exercise.equals(r.exercise()))
                        .filter(r -> matches(r, args))
                        .toList();
        var result = summary(rows);
        result.put("trainingDays", rows.stream().map(Row::day).distinct().count());
        result.put("from", from);
        result.put("to", to);
        result.put("programId", program);
        result.put("sessionsPerWeek", round((int) result.get("sessions") * 7.0 / days));
        if (group.equals("sets")) result.put("page", page(rows, offset));
        else if (!group.equals("total")) {
            Map<String, List<Row>> groups = new TreeMap<>();
            if (group.equals("muscle")) byMuscle(user, rows, groups);
            else
                for (Row row : rows)
                    groups.computeIfAbsent(key(group, row), k -> new ArrayList<>()).add(row);
            var buckets =
                    groups.entrySet().stream()
                            .skip(offset)
                            .limit(PAGE)
                            .map(e -> Map.of("key", e.getKey(), "metrics", summary(e.getValue())))
                            .toList();
            result.put("groups", buckets);
            result.put("groupCount", groups.size());
        }
        return result;
    }

    private boolean matches(Row r, JsonNode a) {
        if ("warmup".equals(r.kind()) && !a.path("includeWarmups").asBoolean(false)) return false;
        if (a.has("setType") && !r.kind().equals(a.get("setType").asString())) return false;
        return range(r.reps(), a, "Reps")
                && range(r.grams(), a, "Grams")
                && range(r.rpe(), a, "RpeTenths");
    }

    private boolean range(Integer value, JsonNode a, String field) {
        return (!a.has("min" + field) || value != null && value >= a.get("min" + field).asInt())
                && (!a.has("max" + field)
                        || value != null && value <= a.get("max" + field).asInt());
    }

    private void byMuscle(UUID user, List<Row> rows, Map<String, List<Row>> groups) {
        var catalog = reads.catalog(user, null);
        var names = new HashMap<UUID, String>();
        catalog.muscles().forEach(m -> names.put(m.id(), m.name()));
        var keys = new HashMap<UUID, List<String>>();
        catalog.exercises()
                .forEach(
                        e ->
                                keys.put(
                                        e.id(),
                                        e.muscles().stream()
                                                .map(
                                                        m ->
                                                                m.role()
                                                                        + ": "
                                                                        + names.get(
                                                                                m.muscleGroupId()))
                                                .distinct()
                                                .toList()));
        for (Row r : rows)
            for (String key : keys.getOrDefault(r.exercise(), List.of()))
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
    }

    private String key(String group, Row row) {
        return switch (group) {
            case "day" -> row.day().toString();
            case "week" -> row.day().with(DayOfWeek.MONDAY).toString();
            case "month" -> YearMonth.from(row.day()).toString();
            case "exercise" -> row.exercise().toString();
            case "program" -> Objects.toString(row.program(), "unlinked");
            case "reps" -> row.exercise() + " / " + row.reps();
            case "workout" -> row.day() + " / " + row.workout();
            default -> throw new IllegalArgumentException();
        };
    }

    private Map<String, Object> summary(List<Row> rows) {
        var result = new LinkedHashMap<String, Object>();
        var sessions = new HashSet<UUID>();
        var maxes = new TreeMap<LocalDate, Double>();
        var zones = new TreeMap<String, Integer>();
        var rpe = new DoubleSummaryStatistics();
        var intensity = new DoubleSummaryStatistics();
        double volume = 0;
        long reps = 0;
        Row best = null;
        boolean single = !rows.isEmpty();
        for (var r : rows) {
            sessions.add(r.workout());
            single &= rows.getFirst().exercise().equals(r.exercise());
            if (r.reps() != null) reps += r.reps();
            if (r.rpe() != null) rpe.accept(r.rpe() / 10.0);
            if (r.grams() == null) continue;
            if (best == null || r.grams() > best.grams()) best = r;
            if (r.reps() != null) volume += r.grams() / 1000.0 * r.reps();
            if (r.max() != null) {
                double percent = 100.0 * r.grams() / r.max();
                intensity.accept(percent);
                zones.merge(
                        percent < 60
                                ? "<60"
                                : percent < 70
                                        ? "60–70"
                                        : percent < 80 ? "70–80" : percent < 90 ? "80–90" : "90+",
                        1,
                        Integer::sum);
            }
            if (r.curve() != null && r.reps() != null && r.reps() > 0 && r.grams() > 0)
                maxes.merge(r.day(), estimate(r), Math::max);
        }
        result.put("sessions", sessions.size());
        result.put("sets", rows.size());
        result.put("reps", reps);
        result.put("volumeKg", round(volume));
        result.put(
                "durationMs", rows.stream().filter(r -> r.ms() != null).mapToLong(Row::ms).sum());
        result.put(
                "distanceM",
                rows.stream().filter(r -> r.meters() != null).mapToLong(Row::meters).sum());
        result.put("rpeSamples", rpe.getCount());
        result.put("avgRpe", rpe.getCount() > 0 ? round(rpe.getAverage()) : null);
        result.put(
                "avgPercent1RM", intensity.getCount() > 0 ? round(intensity.getAverage()) : null);
        result.put("zonesPercent1RM", zones);
        if (single) {
            result.put("exercise", rows.getFirst().name());
            if (best != null)
                result.put(
                        "best",
                        Map.of(
                                "grams",
                                best.grams(),
                                "day",
                                best.day(),
                                "workout",
                                best.workout()));
            if (!maxes.isEmpty()) trend(result, maxes);
        }
        return result;
    }

    // Кривые Sizy E1RM_V1_NUZZO_2024 и резервная формула Wathan, как в мобильном дневнике.
    private double estimate(Row row) {
        double effective = row.reps() + (row.rpe() == null ? 0 : 10 - row.rpe() / 10.0);
        var points = "bench".equals(row.curve()) ? BENCH : GENERAL;
        double intensity = (48.8 + 53.8 * Math.exp(-.075 * effective)) / 100;
        for (int i = 1; i < points.length; i++)
            if (effective <= points[i]) {
                double fraction = (effective - points[i - 1]) / (points[i] - points[i - 1]);
                intensity = INTENSITY[i - 1] + fraction * (INTENSITY[i] - INTENSITY[i - 1]);
                break;
            }
        return row.grams() / 1000.0 / intensity;
    }

    private void trend(Map<String, Object> out, TreeMap<LocalDate, Double> values) {
        var first = values.firstEntry();
        var last = values.lastEntry();
        long days = ChronoUnit.DAYS.between(first.getKey(), last.getKey());
        double delta = last.getValue() - first.getValue();
        out.put("peakE1rmKg", round(Collections.max(values.values())));
        out.put("firstE1rmKg", round(first.getValue()));
        out.put("lastE1rmKg", round(last.getValue()));
        if (days > 0) out.put("kgPerWeek", round(delta * 7 / days));
        var recent = values.tailMap(last.getKey().minusDays(42));
        if (recent.size() >= 4 && ChronoUnit.DAYS.between(recent.firstKey(), last.getKey()) >= 21)
            out.put(
                    "possiblePlateau",
                    Collections.max(recent.values()) / Collections.min(recent.values()) <= 1.02);
    }

    private Object adherence(UUID user, LocalDate from, LocalDate to, UUID program, int offset) {
        var planned = new ArrayList<PlannedSummary>();
        for (var day = from; !day.isAfter(to); day = day.plusDays(365)) {
            var end = day.plusDays(364);
            reads.timeline(user, null, day, end.isAfter(to) ? to : end).planned().stream()
                    .filter(p -> program == null || program.equals(p.programId()))
                    .forEach(planned::add);
        }
        var today = LocalDate.now(clock);
        var due =
                planned.stream()
                        .filter(
                                p ->
                                        p.workoutId() != null
                                                || p.skipped()
                                                || p.scheduledDate().isBefore(today))
                        .toList();
        var missed =
                due.stream()
                        .filter(p -> p.workoutId() == null)
                        .map(
                                p ->
                                        Map.of(
                                                "id",
                                                p.id(),
                                                "date",
                                                p.scheduledDate(),
                                                "skipped",
                                                p.skipped(),
                                                "title",
                                                Objects.toString(p.title(), "")))
                        .toList();
        var result = new LinkedHashMap<String, Object>();
        result.put("scheduled", planned.size());
        result.put("due", due.size());
        result.put("completed", due.size() - missed.size());
        result.put(
                "percent",
                due.isEmpty() ? null : round(100.0 * (due.size() - missed.size()) / due.size()));
        result.put("missed", page(missed, offset));
        return result;
    }

    private Object targets(UUID user, LocalDate from, LocalDate to, UUID program, int offset) {
        var rows = repository.targets(user, from, to, program);
        int completed = 0, below = 0;
        for (var r : rows) {
            boolean done = "completed".equals(r.get("status"));
            boolean under =
                    done
                            && (less(r, "weight_grams", "target_weight_grams")
                                    || less(r, "repetitions", "min_reps")
                                    || less(r, "duration_ms", "target_ms")
                                    || less(r, "distance_m", "target_distance_m"));
            if (done) completed++;
            if (under) below++;
            r.put("belowTarget", under);
        }
        return Map.of(
                "plannedSets",
                rows.size(),
                "completed",
                completed,
                "belowTarget",
                below,
                "missed",
                rows.size() - completed,
                "details",
                page(rows, offset));
    }

    private boolean less(Map<String, Object> row, String actual, String planned) {
        return row.get(planned) instanceof Integer target
                && (!(row.get(actual) instanceof Integer value) || value < target);
    }

    private Object page(List<?> rows, int offset) {
        return Map.of(
                "total", rows.size(), "items", rows.stream().skip(offset).limit(PAGE).toList());
    }

    private UUID optionalId(JsonNode args, String key) {
        return args.has(key) ? McpDiary.id(args, key) : null;
    }

    private LocalDate date(JsonNode args, String key) {
        return LocalDate.parse(args.get(key).asString());
    }

    private double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
