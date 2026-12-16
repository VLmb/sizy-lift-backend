package com.sizylift.backend.mcp.service;

import com.sizylift.backend.publication.dto.payload.ProgramPayloadV1;
import com.sizylift.backend.publication.dto.payload.WorkoutPayloadV1;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Короткая запись подходов, как в ячейке таблицы сайта: «рабочие 130×5 ×3 @8», фазы через «; ». Вес в кг,
 * «+» — дополнительный вес, «%» — от 1ПМ, «×N» — подходов подряд.
 */
final class SetNotation {
    static final String LEGEND =
            "вес_кг×повторы, «×N» — подходов подряд, «@8» — RPE, «75%» — от 1ПМ, «+10» — доп. вес;"
                    + " фазы: разминка, топ-сет, рабочие, бэкофф";
    private static final Map<String, String> PHASES =
            Map.of("warmup", "разминка", "top", "топ-сет", "working", "рабочие", "backoff", "бэкофф");
    private static final List<String> ORDER = List.of("warmup", "top", "working", "backoff");
    private static final String DROP = "drop";
    private static final String WORKING = "working";
    private static final int GRAMS_IN_KG = 1000;
    private static final int TENTHS = 10;
    private static final int MS_IN_SECOND = 1000;
    private static final int SECONDS_IN_MINUTE = 60;

    private SetNotation() {}

    /** Значения подхода без привязки к плану или факту. */
    record Values(
            String phase,
            Integer grams,
            Integer percentTenths,
            Integer reps,
            Integer repsMax,
            Integer ms,
            Integer meters,
            Integer rpeTenths) {}

    static Values planned(ProgramPayloadV1.Set set) {
        return new Values(
                phase(set.setType()),
                set.targetWeightGrams(),
                set.targetPercentOneRmTenths(),
                set.repetitions(),
                set.repetitionsMax(),
                set.durationMs(),
                set.targetDistanceM(),
                set.targetRpeTenths());
    }

    static Values actual(WorkoutPayloadV1.Set set) {
        return new Values(
                phase(set.setType()),
                set.weightGrams(),
                null,
                set.repetitions(),
                null,
                set.durationMs(),
                set.distanceM(),
                set.rpeTenths());
    }

    /** Подходы по фазам в постоянном порядке; одинаковые подряд — одной записью с «×N». */
    static String text(List<Values> sets, String resultType) {
        var byPhase = new LinkedHashMap<String, List<Values>>();
        ORDER.forEach(phase -> byPhase.put(phase, new ArrayList<>()));
        sets.forEach(set -> byPhase.getOrDefault(set.phase(), byPhase.get(WORKING)).add(set));
        var parts = new ArrayList<String>();
        byPhase.forEach(
                (phase, list) -> {
                    if (!list.isEmpty()) parts.add(PHASES.get(phase) + " " + grouped(list, resultType));
                });
        return String.join("; ", parts);
    }

    private static String grouped(List<Values> sets, String resultType) {
        var parts = new ArrayList<String>();
        int index = 0;
        while (index < sets.size()) {
            var current = sets.get(index);
            int count = 1;
            while (index + count < sets.size() && same(current, sets.get(index + count))) count++;
            parts.add(one(current, resultType) + (count > 1 ? " ×" + count : ""));
            index += count;
        }
        return String.join(", ", parts);
    }

    private static boolean same(Values a, Values b) {
        Function<Values, List<Integer>> key =
                v ->
                        java.util.Arrays.asList(
                                v.grams(),
                                v.percentTenths(),
                                v.reps(),
                                v.repsMax(),
                                v.ms(),
                                v.meters(),
                                v.rpeTenths());
        return Objects.equals(key.apply(a), key.apply(b));
    }

    private static String one(Values set, String resultType) {
        var text =
                switch (resultType) {
                    case "duration" -> time(set.ms());
                    case "distance_time" -> distance(set);
                    case "reps" -> reps(set) + " повт.";
                    case "added_weight_reps" -> "+" + load(set) + "×" + reps(set);
                    case "free" -> "свободно";
                    default -> load(set) + "×" + reps(set);
                };
        return set.rpeTenths() == null ? text : text + " @" + decimal(set.rpeTenths(), TENTHS);
    }

    private static String load(Values set) {
        if (set.grams() != null) return decimal(set.grams(), GRAMS_IN_KG);
        if (set.percentTenths() != null) return decimal(set.percentTenths(), TENTHS) + "%";
        return "?";
    }

    private static String reps(Values set) {
        if (set.reps() == null) return "макс";
        return set.repsMax() == null ? set.reps().toString() : set.reps() + "–" + set.repsMax();
    }

    private static String distance(Values set) {
        var meters = set.meters() == null ? null : set.meters() + " м";
        var time = set.ms() == null ? null : time(set.ms());
        if (meters == null) return Objects.requireNonNullElse(time, "?");
        return time == null ? meters : meters + " / " + time;
    }

    private static String time(Integer ms) {
        if (ms == null) return "?";
        int seconds = ms / MS_IN_SECOND;
        return seconds < SECONDS_IN_MINUTE
                ? seconds + " с"
                : "%d:%02d".formatted(seconds / SECONDS_IN_MINUTE, seconds % SECONDS_IN_MINUTE);
    }

    private static String phase(String setType) {
        return DROP.equals(setType) ? "backoff" : Objects.requireNonNullElse(setType, WORKING);
    }

    private static String decimal(int value, int scale) {
        return BigDecimal.valueOf(value)
                .divide(BigDecimal.valueOf(scale))
                .stripTrailingZeros()
                .toPlainString();
    }
}
