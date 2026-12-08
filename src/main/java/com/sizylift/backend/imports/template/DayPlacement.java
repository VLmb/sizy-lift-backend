package com.sizylift.backend.imports.template;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Дни тренировок на календаре считает сервер, а не модель: модель пишет день как в источнике («Пн», «2», «A»,
 * «07.12.2026»), а график — шаблоном ({@link Schedule}). Раскладка идёт по всей программе подряд, смещения —
 * от даты старта:
 * <ul>
 *     <li>дата — на эту дату; старт программы — самая ранняя дата источника (или его «старт=»);</li>
 *     <li>день недели — на ближайшую такую дату от начала недели;</li>
 *     <li>чередование («через день», «2 через 1», «2 через 2») — непрерывно через все недели: неделя — очередной
 *     отрезок цикла, её границы — от первой тренировки до дня перед первой тренировкой следующей недели;</li>
 *     <li>номера тренировок без графика — через день от начала недели (1 → 0, 2 → 2, 3 → 4, 4 → 6), если тренировок
 *     больше четырёх — подряд.</li>
 * </ul>
 * Неделя без дат и чередования занимает 7 дней. Неделя с датами начинается с первой даты и заканчивается перед
 * следующей неделей, но не позже, чем через 7 дней, если до неё перерыв.
 */
public final class DayPlacement {
    public static final int DAYS_PER_WEEK = 7;
    private static final int EVERY_OTHER_DAY_LIMIT = 4;
    private static final int GAP = 2;
    private static final int PREFIX = 2;
    /** Дата дальше этого от предыдущей даты источника — опечатка, а не расписание: день ставится как без даты. */
    private static final int MAX_DATE_GAP = 400;
    private static final LocalDate ANY_YEAR = LocalDate.of(2000, 1, 1);
    /**
     * Полные названия дней недели: первое слово метки — их начало («Пн», «Ср», «Понед.», «Mon», «Th») или
     * сокращение. «Полное тело» и «Восстановление» — не понедельник и не воскресенье.
     */
    private static final Map<String, DayOfWeek> WEEKDAY_NAMES = Map.ofEntries(
            Map.entry("понедельник", DayOfWeek.MONDAY), Map.entry("monday", DayOfWeek.MONDAY),
            Map.entry("вторник", DayOfWeek.TUESDAY), Map.entry("tuesday", DayOfWeek.TUESDAY),
            Map.entry("среда", DayOfWeek.WEDNESDAY), Map.entry("среду", DayOfWeek.WEDNESDAY), Map.entry("wednesday", DayOfWeek.WEDNESDAY),
            Map.entry("четверг", DayOfWeek.THURSDAY), Map.entry("thursday", DayOfWeek.THURSDAY),
            Map.entry("пятница", DayOfWeek.FRIDAY), Map.entry("пятницу", DayOfWeek.FRIDAY), Map.entry("friday", DayOfWeek.FRIDAY),
            Map.entry("суббота", DayOfWeek.SATURDAY), Map.entry("субботу", DayOfWeek.SATURDAY), Map.entry("saturday", DayOfWeek.SATURDAY),
            Map.entry("воскресенье", DayOfWeek.SUNDAY), Map.entry("sunday", DayOfWeek.SUNDAY));
    private static final Map<String, DayOfWeek> WEEKDAY_SHORT = Map.of(
            "пн", DayOfWeek.MONDAY, "вт", DayOfWeek.TUESDAY, "ср", DayOfWeek.WEDNESDAY, "чт", DayOfWeek.THURSDAY,
            "пт", DayOfWeek.FRIDAY, "сб", DayOfWeek.SATURDAY, "вс", DayOfWeek.SUNDAY);
    private static final java.util.regex.Pattern FIRST_WORD = java.util.regex.Pattern.compile("^[^\\p{L}]*(\\p{L}+)");

    private DayPlacement() { }

    /**
     * Дни одной недели. {@code labels} — метки дней по порядку; {@code fixed} — смещение дня из черновика, сохранённого
     * до появления меток в черновике (иначе null); {@code fixedStart} — начало такой недели. {@code copyOf} — неделя,
     * у которой взяты дни: её даты не повторяются, неделя ставится следом за предыдущей.
     */
    public record WeekDays(int number, List<String> labels, List<Integer> fixed, Integer fixedStart, Integer copyOf) {
        public WeekDays {
            labels = labels == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(labels));
            fixed = fixed == null ? Collections.nCopies(labels.size(), null) : Collections.unmodifiableList(new ArrayList<>(fixed));
        }

        public WeekDays(int number, List<String> labels) { this(number, labels, null, null, null); }
    }

    /** Неделя на календаре: первый и последний день недели и дни тренировок, всё — в днях от старта программы. */
    public record Placed(int start, int end, List<Integer> offsets) { }

    /**
     * Раскладка программы. {@code origin} — дата, от которой считаются смещения; {@code fromSource} — она взята
     * из источника (даты или «старт=»), а не из выбора пользователя.
     */
    public record Layout(LocalDate origin, boolean fromSource, Map<Integer, Placed> weeks) {
        public Optional<LocalDate> sourceStart() { return fromSource ? Optional.of(origin) : Optional.empty(); }
    }

    private static final class Draft {
        int start;
        int last;
        Integer natural;
        boolean anchored;
        List<Integer> offsets;
    }

    public static Layout place(List<WeekDays> weeks, Schedule schedule, LocalDate startDate) {
        var dates = dates(weeks, schedule, startDate);
        LocalDate first = null;
        for (var list : dates) for (var date : list) if (date != null && (first == null || date.isBefore(first))) first = date;
        var declared = schedule.startDate(startDate).orElse(null);
        var origin = declared == null ? first : first == null || !first.isBefore(declared) ? declared : first;
        boolean fromSource = origin != null;
        if (origin == null) origin = startDate;

        var drafts = new ArrayList<Draft>();
        var byNumber = new LinkedHashMap<Integer, Draft>();
        int cursor = 0;
        int rotationIndex = 0;
        for (int w = 0; w < weeks.size(); w++) {
            var week = weeks.get(w);
            var draft = new Draft();
            var source = week.copyOf() == null ? null : byNumber.get(week.copyOf());
            if (source != null && source.anchored && !schedule.rotation()) {
                // Повтор недели с датами: тот же ритм дней следом за предыдущей неделей.
                int length = (source.natural != null ? source.natural : Math.max(source.last, source.start + DAYS_PER_WEEK - 1))
                        - source.start + 1;
                int shift = cursor - source.start;
                draft.start = cursor;
                draft.offsets = source.offsets.stream().map(offset -> offset + shift).toList();
                draft.natural = draft.start + length - 1;
            } else {
                rotationIndex = days(week, dates.get(w), draft, w == 0, cursor, schedule, origin, rotationIndex);
            }
            draft.last = draft.offsets.stream().mapToInt(Integer::intValue).max().orElse(draft.start);
            if (draft.anchored && !draft.offsets.isEmpty()) {
                cursor = Math.max(draft.last + 1, schedule.rotation()
                        ? rotationDay(schedule, rotationIndex) : draft.start + DAYS_PER_WEEK);
            } else {
                if (draft.natural == null) draft.natural = draft.start + DAYS_PER_WEEK - 1;
                cursor = draft.natural + 1;
            }
            drafts.add(draft);
            byNumber.put(week.number(), draft);
        }

        var result = new LinkedHashMap<Integer, Placed>();
        Integer previousLength = null;
        for (int w = 0; w < drafts.size(); w++) {
            var draft = drafts.get(w);
            int end;
            if (draft.natural != null) end = draft.natural;
            else if (w + 1 < drafts.size())
                end = Math.min(drafts.get(w + 1).start - 1, Math.max(draft.last, draft.start + DAYS_PER_WEEK - 1));
            else end = draft.start + (previousLength == null ? DAYS_PER_WEEK : previousLength) - 1;
            end = Math.max(end, Math.max(draft.last, draft.start));
            previousLength = end - draft.start + 1;
            result.put(weeks.get(w).number(), new Placed(draft.start, end, draft.offsets));
        }
        return new Layout(origin, fromSource, result);
    }

    /**
     * Дни недели без повтора дат. Даты и сохранённые смещения закрепляют день; день недели — от начала недели;
     * остальное — чередованием графика или по неделе. Возвращает номер следующей тренировки чередования.
     */
    private static int days(WeekDays week, List<LocalDate> dates, Draft draft, boolean first, int cursor, Schedule schedule,
                            LocalDate origin, int rotationIndex) {
        int count = week.labels().size();
        var offsets = new Integer[count];
        Integer anchoredStart = week.fixedStart();
        for (int i = 0; i < count; i++) {
            Integer offset = dates.get(i) != null ? (Integer) (int) ChronoUnit.DAYS.between(origin, dates.get(i))
                    : week.copyOf() == null ? week.fixed().get(i) : null;
            if (offset == null) continue;
            offsets[i] = offset;
            draft.anchored = true;
            if (week.fixedStart() == null && (anchoredStart == null || offset < anchoredStart)) anchoredStart = offset;
        }
        // Первая неделя начинается в день старта, даже если первая дата позже «старт=».
        draft.start = !draft.anchored ? cursor : first && week.fixedStart() == null ? 0 : anchoredStart;
        int numbered = 0;
        for (int i = 0; i < count; i++) if (offsets[i] == null && weekday(week.labels().get(i)).isEmpty()) numbered++;
        int index = 0;
        Integer previous = null;
        for (int i = 0; i < count; i++) {
            if (offsets[i] != null) {
                previous = offsets[i];
                if (schedule.rotation()) rotationIndex++;
                continue;
            }
            var weekday = weekday(week.labels().get(i));
            if (weekday.isPresent()) {
                var weekStart = origin.plusDays(draft.start).getDayOfWeek().getValue();
                offsets[i] = draft.start + Math.floorMod(weekday.get().getValue() - weekStart, DAYS_PER_WEEK);
            } else if (draft.anchored) {
                // День без даты среди дат — следом за предыдущим днём.
                offsets[i] = previous == null ? draft.start : previous + 1;
                if (schedule.rotation()) rotationIndex++;
            } else if (schedule.rotation()) {
                offsets[i] = rotationDay(schedule, rotationIndex++);
            } else {
                int offset = numbered <= EVERY_OTHER_DAY_LIMIT ? index * GAP : index;
                offsets[i] = draft.start + Math.min(offset, DAYS_PER_WEEK - 1);
                index++;
            }
            previous = offsets[i];
        }
        draft.offsets = List.of(offsets);
        if (!draft.anchored && schedule.rotation() && numbered > 0) {
            draft.start = Math.min(draft.start, draft.offsets.stream().mapToInt(Integer::intValue).min().orElse(draft.start));
            draft.natural = rotationDay(schedule, rotationIndex) - 1;
        }
        if (week.fixedStart() != null) draft.natural = week.fixedStart() + DAYS_PER_WEEK - 1;
        return rotationIndex;
    }

    /** День тренировки с номером {@code index} (с нуля) при непрерывном чередовании от старта программы. */
    private static int rotationDay(Schedule schedule, int index) {
        int size = schedule.slots().size();
        return index / size * schedule.period() + schedule.slots().get(index % size);
    }

    /**
     * Даты меток по порядку программы. Год без указания — ближайший к предыдущей дате (к старту — для первой);
     * дни повторов недель дат не повторяют.
     */
    private static List<List<LocalDate>> dates(List<WeekDays> weeks, Schedule schedule, LocalDate startDate) {
        boolean numeric = schedule.kind() == Schedule.Kind.DATES;
        var reference = schedule.startDate(startDate).orElse(startDate);
        LocalDate previous = null;
        var result = new ArrayList<List<LocalDate>>();
        for (var week : weeks) {
            var list = new ArrayList<LocalDate>();
            for (var label : week.labels()) {
                LocalDate date = null;
                if (week.copyOf() == null && label != null && !label.isBlank())
                    date = Schedule.date(label, previous == null ? reference : previous, numeric).orElse(null);
                if (date != null && previous != null && Math.abs(ChronoUnit.DAYS.between(previous, date)) > MAX_DATE_GAP) date = null;
                if (date != null) previous = date;
                list.add(date);
            }
            result.add(list);
        }
        return result;
    }

    /** Метка сама ставит день на календарь: в ней дата или день недели, а не номер или буква тренировки. */
    public static boolean anchors(String label) {
        return label != null && (weekday(label).isPresent() || Schedule.date(label, ANY_YEAR, true).isPresent());
    }

    static Optional<DayOfWeek> weekday(String label) {
        if (label == null) return Optional.empty();
        var word = FIRST_WORD.matcher(label.toLowerCase(Locale.ROOT).replace('ё', 'е'));
        if (!word.find() || word.group(1).length() < PREFIX) return Optional.empty();
        var text = word.group(1);
        var shortName = WEEKDAY_SHORT.get(text);
        if (shortName != null) return Optional.of(shortName);
        return WEEKDAY_NAMES.entrySet().stream().filter(entry -> entry.getKey().startsWith(text)).map(Map.Entry::getValue)
                .findFirst();
    }
}
