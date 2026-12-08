package com.sizylift.backend.imports.template;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * График программы из строки каркаса «График: <шаблон> | старт=<дата>»: как тренировки ложатся на календарь.
 * Шаблоны (docs/imports.md, «Дни и даты»):
 * <ul>
 *     <li>{@code дни недели} — у тренировок есть дни недели;</li>
 *     <li>{@code N в неделю} — номера тренировок в календарной неделе;</li>
 *     <li>{@code через день}, {@code каждый день}, {@code раз в N дня}, {@code N через M} и цепочка
 *     {@code 2 через 1, 1 через 2} — непрерывное чередование тренировок и отдыха без привязки к неделе;</li>
 *     <li>{@code даты} — у тренировок календарные даты.</li>
 * </ul>
 * Шаблон, который сервер не узнал, — {@link Kind#AUTO}: дни недели и даты в метках дней всё равно учитываются,
 * номера раскладываются по неделе, как раньше. {@code старт} — дата начала, если источник её называет.
 */
public record Schedule(Kind kind, List<Integer> slots, int period, String start) {
    public enum Kind { AUTO, WEEKDAYS, WEEKLY, ROTATION, DATES }

    public static final Schedule AUTO = new Schedule(Kind.AUTO, List.of(), 0, "");
    /** Самый длинный повторяющийся цикл чередования, дней. */
    static final int MAX_PERIOD = 28;
    private static final int YEAR_WINDOW = 1;
    private static final Pattern PAIR = Pattern.compile("(\\d{1,2})\\s*(?:через|/|on)\\s*(\\d{1,2})(?:\\s*off)?");
    private static final Pattern ONCE_IN = Pattern.compile("раз\\s+в\\s+(\\d{1,2})\\s*(?:дн|сут)|every\\s+(\\d{1,2})(?:st|nd|rd|th)?\\s+days?");
    private static final Pattern WEEKLY = Pattern.compile("в\\s*неделю|per\\s*week|a\\s*week|weekly");
    private static final Pattern ISO = Pattern.compile("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})(?!\\d)");
    private static final Pattern NUMERIC = Pattern.compile("(?<![\\d.])(\\d{1,2})[./](\\d{1,2})(?:[./](\\d{4}|\\d{2}))?(?![\\d./])");
    private static final Pattern WORD_FIRST = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*(?:-?го\\s+)?([a-zа-я]{3,})\\.?(?:\\s+(\\d{4}))?");
    private static final Pattern MONTH_FIRST = Pattern.compile("([a-z]{3,})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?(?!\\d)");
    private static final Pattern MONTH_WORD = Pattern.compile("янв(?:аря|арь)?|фев(?:раля|раль)?|мар(?:та|т)?|апр(?:еля|ель)?"
            + "|ма[яй]|июн[яь]?|июл[яь]?|авг(?:уста|уст)?|сен(?:т|тября|тябрь)?|окт(?:ября|ябрь)?|ноя(?:бря|брь)?|дек(?:абря|абрь)?"
            + "|jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?"
            + "|nov(?:ember)?|dec(?:ember)?");
    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("янв", 1), Map.entry("фев", 2), Map.entry("мар", 3), Map.entry("апр", 4), Map.entry("мая", 5),
            Map.entry("май", 5), Map.entry("июн", 6), Map.entry("июл", 7), Map.entry("авг", 8), Map.entry("сен", 9),
            Map.entry("окт", 10), Map.entry("ноя", 11), Map.entry("дек", 12),
            Map.entry("jan", 1), Map.entry("feb", 2), Map.entry("mar", 3), Map.entry("apr", 4), Map.entry("may", 5),
            Map.entry("jun", 6), Map.entry("jul", 7), Map.entry("aug", 8), Map.entry("sep", 9), Map.entry("oct", 10),
            Map.entry("nov", 11), Map.entry("dec", 12));

    public Schedule {
        slots = slots == null ? List.of() : List.copyOf(slots);
        start = start == null ? "" : start.strip();
    }

    /** Тело строки «График:» как её хранит каркас: шаблон и, через «|», ключи. Пусто — {@link #AUTO}. */
    public static Schedule parse(String line) {
        if (line == null || line.isBlank()) return AUTO;
        var parts = ProgramLine.Parts.of(line);
        var start = parts.value("старт");
        var text = normalize(parts.head());
        var rotation = rotation(text);
        if (rotation != null) return new Schedule(Kind.ROTATION, rotation.slots, rotation.period, start);
        if (text.contains("дат") || text.contains("date")) return new Schedule(Kind.DATES, List.of(), 0, start);
        if (WEEKLY.matcher(text).find()) return new Schedule(Kind.WEEKLY, List.of(), 0, start);
        if (text.contains("недел") && text.contains("дн") || text.contains("weekday") || text.contains("days of the week"))
            return new Schedule(Kind.WEEKDAYS, List.of(), 0, start);
        return new Schedule(Kind.AUTO, List.of(), 0, start);
    }

    public boolean rotation() { return kind == Kind.ROTATION; }

    /** Дата старта из источника: год без указания — ближайший к {@code reference}. */
    public Optional<LocalDate> startDate(LocalDate reference) {
        return start.isEmpty() ? Optional.empty() : date(start, reference, true);
    }

    private record Rotation(List<Integer> slots, int period) { }

    /** Чередование: тренировочные дни цикла (смещения от начала цикла) и его длина. */
    private static Rotation rotation(String text) {
        var slots = new ArrayList<Integer>();
        int period = 0;
        var pairs = PAIR.matcher(text);
        while (pairs.find()) {
            int on = Integer.parseInt(pairs.group(1));
            int off = Integer.parseInt(pairs.group(2));
            if (on < 1) return null;
            for (int i = 0; i < on; i++) slots.add(period + i);
            period += on + off;
            if (period > MAX_PERIOD) return null;
        }
        if (!slots.isEmpty()) return new Rotation(slots, period);
        var once = ONCE_IN.matcher(text);
        if (once.find()) {
            int days = Integer.parseInt(once.group(1) != null ? once.group(1) : once.group(2));
            return days < 1 || days > MAX_PERIOD ? null : new Rotation(List.of(0), days);
        }
        if (text.contains("через день") || text.contains("every other day")) return new Rotation(List.of(0), 2);
        if (text.contains("каждый день") || text.contains("ежедневно") || text.contains("подряд")
                || text.contains("daily") || text.contains("every day")) return new Rotation(List.of(0), 1);
        return null;
    }

    /**
     * Дата в метке дня: «2026-12-07», «07.12.2026», «07.12.26», «7 декабря», «Dec 7» — всегда; «07.12» без года —
     * только если {@code numeric}: в программе без дат «2.1» может значить «неделя 2, день 1». Год без указания —
     * ближайший к {@code reference}.
     */
    static Optional<LocalDate> date(String label, LocalDate reference, boolean numeric) {
        var text = normalize(label);
        var iso = ISO.matcher(text);
        if (iso.find()) return of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)));
        var digits = NUMERIC.matcher(text);
        if (digits.find() && (numeric || digits.group(3) != null)) {
            int day = Integer.parseInt(digits.group(1));
            int month = Integer.parseInt(digits.group(2));
            if (digits.group(3) == null) return nearest(day, month, reference);
            int year = Integer.parseInt(digits.group(3));
            return of(year < 100 ? 2000 + year : year, month, day);
        }
        var word = WORD_FIRST.matcher(text);
        while (word.find()) {
            var month = month(word.group(2));
            if (month == null) continue;
            int day = Integer.parseInt(word.group(1));
            return word.group(3) == null ? nearest(day, month, reference) : of(Integer.parseInt(word.group(3)), month, day);
        }
        var english = MONTH_FIRST.matcher(text);
        while (english.find()) {
            var month = month(english.group(1));
            if (month == null) continue;
            int day = Integer.parseInt(english.group(2));
            return english.group(3) == null ? nearest(day, month, reference) : of(Integer.parseInt(english.group(3)), month, day);
        }
        return Optional.empty();
    }

    private static Integer month(String word) {
        return MONTH_WORD.matcher(word).matches() ? MONTHS.get(word.substring(0, 3)) : null;
    }

    private static Optional<LocalDate> nearest(int day, int month, LocalDate reference) {
        LocalDate best = null;
        for (int year = reference.getYear() - YEAR_WINDOW; year <= reference.getYear() + YEAR_WINDOW; year++) {
            var candidate = of(year, month, day).orElse(null);
            if (candidate == null) continue;
            if (best == null || distance(candidate, reference) < distance(best, reference)) best = candidate;
        }
        return Optional.ofNullable(best);
    }

    private static long distance(LocalDate a, LocalDate b) { return Math.abs(ChronoUnit.DAYS.between(a, b)); }

    private static Optional<LocalDate> of(int year, int month, int day) {
        try {
            return Optional.of(LocalDate.of(year, month, day));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static String normalize(String text) {
        return text.strip().toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("\\s+", " ");
    }
}
