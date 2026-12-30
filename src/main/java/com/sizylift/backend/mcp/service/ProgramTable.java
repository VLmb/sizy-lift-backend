package com.sizylift.backend.mcp.service;

import com.sizylift.backend.inbox.config.CoachCalendar;
import com.sizylift.backend.publication.dto.payload.ProgramPayloadV1;
import com.sizylift.backend.publication.dto.payload.ProgramPayloadV1.PlannedWorkout;
import com.sizylift.backend.publication.dto.payload.WorkoutPayloadV1;
import com.sizylift.backend.web.dto.WebDtos.PlannedSummary;
import com.sizylift.backend.web.dto.WebDtos.WorkoutSummary;
import com.sizylift.backend.web.service.WebReadService;

import org.springframework.stereotype.Service;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Программа так, как её показывает таблица сайта: день — тренировка по порядку в неделе, строка — место упражнения,
 * столбцы — недели. У ячейки — путь к упражнению в документе программы (для правки через preview_document), план
 * короткой записью и, у выполненной тренировки, факт и упражнение, сделанное вместо планового.
 */
@Service
public class ProgramTable {
    private static final long MAX_PERIOD_DAYS = 366;
    private static final String SUPERSET = "суперсет";
    private static final String CIRCUIT = "круг";
    private static final String CIRCUIT_TYPE = "circuit";
    private final WebReadService reads;
    private final CoachCalendar calendar;
    private final ObjectMapper json;

    ProgramTable(WebReadService reads, CoachCalendar calendar, ObjectMapper json) {
        this.reads = reads;
        this.calendar = calendar;
        this.json = json;
    }

    /** {@code week} — номер недели по порядку с 1, 0 — все недели. */
    Object view(UUID caller, UUID owner, UUID programId, int week) {
        var response = reads.program(caller, owner, programId);
        var program = response.program();
        var weeks = weeks(program);
        if (week > weeks.size()) throw new IllegalArgumentException();
        var execution = execution(caller, owner, weeks, week);
        var result =
                json.createObjectNode()
                        .put("programId", programId.toString())
                        .put("revision", response.revision())
                        .put("name", program.name())
                        .put("status", program.status())
                        .put("notation", SetNotation.LEGEND);
        var weekRows = result.putArray("weeks");
        for (int i = 0; i < weeks.size(); i++) {
            if (week != 0 && week != i + 1) continue;
            var w = weeks.get(i).week();
            weekRows.addObject()
                    .put("week", i + 1)
                    .put("name", w.name())
                    .put("startDate", w.startDate().toString())
                    .put("endDate", w.endDate().toString())
                    .put("path", weeks.get(i).path());
        }
        var days = result.putArray("days");
        var layout = layout(weeks);
        for (int i = 0; i < layout.size(); i++) days.add(day(i + 1, layout.get(i), weeks, week, execution));
        return result;
    }

    /** Неделя программы по порядку дат и её путь в документе. */
    private record IndexedWeek(ProgramPayloadV1.Week week, String path) {}

    /** Упражнение недели в строке дня. */
    private record Cell(
            PlannedWorkout workout, ProgramPayloadV1.Exercise exercise, String path, boolean replaced) {}

    private static final class Slot {
        /** Место из программы (docs/exercise-slots.md); без чередования — {@code null}. */
        UUID id;
        final UUID exerciseId;
        final String name;
        final String group;
        final Cell[] cells;

        Slot(UUID exerciseId, String name, String group, int weeks) {
            this.exerciseId = exerciseId;
            this.name = name;
            this.group = group;
            this.cells = new Cell[weeks];
        }
    }

    private static final class Day {
        final PlannedWorkout[] workouts;
        final List<Slot> slots = new ArrayList<>();

        Day(int weeks) {
            this.workouts = new PlannedWorkout[weeks];
        }
    }

    /** Выполнение плана: сделанные тренировки, даты с переносами, факт и упражнение по подходам плана. */
    private record Execution(
            Map<UUID, WorkoutSummary> done,
            Map<UUID, LocalDate> scheduled,
            Map<UUID, WorkoutPayloadV1.Set> facts,
            Map<UUID, WorkoutPayloadV1.Exercise> performed,
            LocalDate today) {}

    private static List<IndexedWeek> weeks(ProgramPayloadV1 program) {
        var list = new ArrayList<IndexedWeek>();
        for (int c = 0; c < program.cycles().size(); c++) {
            var cycle = program.cycles().get(c);
            for (int w = 0; w < cycle.weeks().size(); w++)
                list.add(new IndexedWeek(cycle.weeks().get(w), "/cycles/" + c + "/weeks/" + w));
        }
        list.sort(Comparator.comparing(item -> item.week().startDate()));
        return list;
    }

    /** Тот же разбор, что у таблицы сайта (program-table.ts, programTable). */
    private static List<Day> layout(List<IndexedWeek> weeks) {
        var days = new ArrayList<Day>();
        var ordered = weeks.stream().map(week -> ordered(week.week())).toList();
        var places = places(ordered);
        for (int col = 0; col < weeks.size(); col++) {
            var indexed = weeks.get(col);
            for (int index = 0; index < ordered.get(col).size(); index++) {
                if (days.size() <= index) days.add(new Day(weeks.size()));
                var workout = ordered.get(col).get(index);
                var path =
                        indexed.path()
                                + "/workouts/"
                                + indexed.week().workouts().indexOf(workout);
                place(days.get(index), col, workout, path, places.get(index));
            }
        }
        return days;
    }

    private static List<PlannedWorkout> ordered(ProgramPayloadV1.Week week) {
        return week.workouts().stream()
                .sorted(
                        Comparator.comparing(PlannedWorkout::workoutDate)
                                .thenComparing(PlannedWorkout::position))
                .toList();
    }

    private record Flat(ProgramPayloadV1.Exercise exercise, String path, String group) {}

    private static void place(
            Day day, int col, PlannedWorkout workout, String path, Map<UUID, Set<UUID>> places) {
        day.workouts[col] = workout;
        var flat = new ArrayList<Flat>();
        for (int b = 0; b < workout.blocks().size(); b++) {
            var block = workout.blocks().get(b);
            var group =
                    block.exercises().size() > 1
                            ? CIRCUIT_TYPE.equals(block.blockType()) ? CIRCUIT : SUPERSET
                            : null;
            for (int e = 0; e < block.exercises().size(); e++)
                flat.add(
                        new Flat(
                                block.exercises().get(e),
                                path + "/blocks/" + b + "/exercises/" + e,
                                group));
        }
        for (int position = 0; position < flat.size(); position++) {
            var item = flat.get(position);
            var exercise = item.exercise();
            var exerciseId = exercise.exerciseId();
            var place = placeId(exercise, flat, places);
            var slot =
                    day.slots.stream()
                            .filter(
                                    s ->
                                            s.cells[col] == null
                                                    && (place != null
                                                            ? place.equals(s.id)
                                                            : s.id == null
                                                                    && s.exerciseId.equals(exerciseId)))
                            .findFirst()
                            .orElse(null);
            // Программы без мест: другое упражнение на том же месте дня — замена этой недели.
            if (slot == null && place == null && position < day.slots.size()) {
                var atPlace = day.slots.get(position);
                if (atPlace.id == null
                        && atPlace.cells[col] == null
                        && flat.stream()
                                .noneMatch(f -> f.exercise().exerciseId().equals(atPlace.exerciseId)))
                    slot = atPlace;
            }
            if (slot == null) {
                slot =
                        new Slot(
                                exerciseId,
                                item.exercise().exerciseName(),
                                item.group(),
                                day.workouts.length);
                slot.id = place;
                day.slots.add(slot);
            }
            slot.cells[col] =
                    new Cell(workout, exercise, item.path(), !exerciseId.equals(slot.exerciseId));
        }
    }

    /**
     * Место упражнения: записанное в программе или, если неделя сделана до чередования и места в ней нет, — то, где
     * это упражнение стоит в других неделях дня.
     */
    private static UUID placeId(
            ProgramPayloadV1.Exercise exercise, List<Flat> flat, Map<UUID, Set<UUID>> places) {
        if (exercise.slot() != null) return exercise.slot().id();
        return places.entrySet().stream()
                .filter(place -> place.getValue().contains(exercise.exerciseId()))
                .map(Map.Entry::getKey)
                .filter(
                        id ->
                                flat.stream()
                                        .map(item -> item.exercise().slot())
                                        .noneMatch(slot -> slot != null && slot.id().equals(id)))
                .findFirst()
                .orElse(null);
    }

    /** Места каждого дня и упражнения, которые на них чередуются. */
    private static List<Map<UUID, Set<UUID>>> places(List<List<PlannedWorkout>> weeks) {
        var days = new ArrayList<Map<UUID, Set<UUID>>>();
        for (var workouts : weeks)
            for (int index = 0; index < workouts.size(); index++) {
                if (days.size() <= index) days.add(new LinkedHashMap<>());
                var day = days.get(index);
                for (var block : workouts.get(index).blocks())
                    for (var exercise : block.exercises())
                        if (exercise.slot() != null)
                            day.computeIfAbsent(exercise.slot().id(), id -> new HashSet<>())
                                    .add(exercise.exerciseId());
            }
        return days;
    }

    private Execution execution(UUID caller, UUID owner, List<IndexedWeek> weeks, int week) {
        var today = calendar.today();
        var facts = new HashMap<UUID, WorkoutPayloadV1.Set>();
        var performed = new HashMap<UUID, WorkoutPayloadV1.Exercise>();
        if (weeks.isEmpty() || weeks.getFirst().week().startDate().isAfter(today))
            return new Execution(Map.of(), Map.of(), facts, performed, today);
        var first = weeks.getFirst().week().startDate();
        var last = weeks.stream().map(w -> w.week().endDate()).max(LocalDate::compareTo).orElse(first);
        var to = last.isAfter(today) ? today : last;
        var from =
                ChronoUnit.DAYS.between(first, to) > MAX_PERIOD_DAYS
                        ? to.minusDays(MAX_PERIOD_DAYS)
                        : first;
        var timeline = reads.timeline(caller, owner, from, to);
        var planned = new HashSet<UUID>();
        for (int i = 0; i < weeks.size(); i++)
            if (week == 0 || week == i + 1)
                weeks.get(i).week().workouts().forEach(p -> planned.add(p.id()));
        var done = new HashMap<UUID, WorkoutSummary>();
        for (var workout : timeline.workouts())
            if (workout.plannedWorkoutId() != null && planned.contains(workout.plannedWorkoutId()))
                done.put(workout.plannedWorkoutId(), workout);
        var scheduled = new HashMap<UUID, LocalDate>();
        for (PlannedSummary p : timeline.planned()) scheduled.put(p.id(), p.scheduledDate());
        for (var summary : done.values()) {
            var workout = reads.workout(caller, owner, summary.id()).workout();
            link(workout, facts, performed);
        }
        return new Execution(done, scheduled, facts, performed, today);
    }

    /** Подход факта и его упражнение по подходу плана: по связи подхода или снимку плана. */
    private static void link(
            WorkoutPayloadV1 workout,
            Map<UUID, WorkoutPayloadV1.Set> facts,
            Map<UUID, WorkoutPayloadV1.Exercise> performed) {
        var plannedOf = new HashMap<UUID, UUID>();
        for (var snapshot : workout.planSetSnapshots())
            if (snapshot.actualSetId() != null)
                plannedOf.put(snapshot.actualSetId(), snapshot.sourcePlannedSetId());
        for (var block : workout.blocks())
            for (var exercise : block.exercises())
                for (var set : exercise.sets()) {
                    var planned = plannedOf.getOrDefault(set.id(), set.sourcePlannedSetId());
                    if (planned == null) continue;
                    facts.put(planned, set);
                    performed.put(planned, exercise);
                }
    }

    private ObjectNode day(
            int number, Day day, List<IndexedWeek> weeks, int week, Execution execution) {
        var first = Arrays.stream(day.workouts).filter(Objects::nonNull).findFirst().orElseThrow();
        var node =
                json.createObjectNode()
                        .put("day", number)
                        .put("title", first.title())
                        .put("weekday", first.workoutDate().getDayOfWeek().toString());
        var dates = node.putArray("workouts");
        for (int col = 0; col < weeks.size(); col++) {
            var workout = day.workouts[col];
            if (workout == null || (week != 0 && week != col + 1)) continue;
            dates.addObject()
                    .put("week", col + 1)
                    .put("workoutId", workout.id().toString())
                    .put("date", dateOf(workout, execution).toString())
                    .put("state", state(workout, execution));
        }
        var rows = node.putArray("rows");
        for (var slot : day.slots) {
            var cells = json.createArrayNode();
            for (int col = 0; col < weeks.size(); col++)
                if (slot.cells[col] != null && (week == 0 || week == col + 1))
                    cells.add(cell(slot.cells[col], col + 1, execution));
            if (cells.isEmpty()) continue;
            var row =
                    rows.addObject()
                            .put("exercise", slot.name)
                            .put("exerciseId", slot.exerciseId.toString());
            if (slot.group != null) row.put("group", slot.group);
            row.set("cells", cells);
        }
        return node;
    }

    private ObjectNode cell(Cell cell, int week, Execution execution) {
        var exercise = cell.exercise();
        var node =
                json.createObjectNode()
                        .put("week", week)
                        .put("path", cell.path())
                        .put(
                                "plan",
                                SetNotation.text(
                                        exercise.sets().stream().map(SetNotation::planned).toList(),
                                        exercise.resultType()));
        if (cell.replaced()) node.put("exercise", exercise.exerciseName());
        if (exercise.planComment() != null) node.put("comment", exercise.planComment());
        if (!execution.done().containsKey(cell.workout().id())) return node;
        var done = new ArrayList<SetNotation.Values>();
        var swaps = new LinkedHashSet<String>();
        for (var set : exercise.sets()) {
            var fact = execution.facts().get(set.id());
            if (fact != null && "completed".equals(fact.completionStatus()))
                done.add(SetNotation.actual(fact));
            var actual = execution.performed().get(set.id());
            if (actual != null && !actual.exerciseId().equals(exercise.exerciseId()))
                swaps.add(actual.exerciseName());
        }
        node.put("fact", done.isEmpty() ? "не сделано" : SetNotation.text(done, exercise.resultType()));
        if (!swaps.isEmpty()) node.put("performedInstead", String.join(" / ", swaps));
        return node;
    }

    private static LocalDate dateOf(PlannedWorkout workout, Execution execution) {
        return execution.scheduled().getOrDefault(workout.id(), workout.workoutDate());
    }

    private static String state(PlannedWorkout workout, Execution execution) {
        if (execution.done().containsKey(workout.id())) return "done";
        var date = dateOf(workout, execution);
        if (date.isBefore(execution.today())) return "missed";
        return date.equals(execution.today()) ? "today" : "planned";
    }
}
