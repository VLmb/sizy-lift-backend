package com.sizylift.backend.mcp.service;

import com.sizylift.backend.access.service.AccessPolicy;
import com.sizylift.backend.inbox.config.CoachCalendar;
import com.sizylift.backend.inbox.dto.InboxDtos.WorkoutFacts;
import com.sizylift.backend.inbox.service.CoachInboxService;
import com.sizylift.backend.publication.dto.payload.AthleteProfilePayloadV1;
import com.sizylift.backend.publication.dto.payload.WorkoutCommentPayloadV1;
import com.sizylift.backend.publication.service.AggregateType;
import com.sizylift.backend.sync.dto.SyncPushRequest.Item;
import com.sizylift.backend.tasks.service.CoachTaskService;
import com.sizylift.backend.web.dto.WebDtos.PlannedSummary;
import com.sizylift.backend.web.dto.WebDtos.ProgramSummary;
import com.sizylift.backend.web.dto.WebDtos.WorkoutSummary;
import com.sizylift.backend.web.repository.CoachRosterRepository.AthleteRow;
import com.sizylift.backend.web.service.CoachRosterService;
import com.sizylift.backend.web.service.WebReadService;

import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.util.*;

/**
 * Режим тренера в MCP: чьи данные читает и пишет вызов ({@code athleteId}), сводки по подопечным и ответ на
 * комментарий. Права — те же, что у сайта: {@link AccessPolicy} при чтении и записи sync.
 */
@Service
public class McpCoach {
    static final String ATHLETE_ID = "athleteId";
    static final String ATHLETE_NAME = "athleteName";
    static final String ACTIVE = "active";
    /** Сводка по подопечному: {@code athleteId} обязателен. */
    static final String SUMMARY = "athlete_summary";
    static final int RECENT_DAYS = 14;
    /** Инструменты, которые читают или пишут данные подопечного по {@code athleteId}. */
    static final Set<String> ATHLETE_TOOLS =
            Set.of(
                    "training_profile",
                    "list_programs",
                    "get_program",
                    "program_table",
                    "calendar",
                    "get_workout",
                    "workout_comments",
                    "search_exercises",
                    "exercise_progress",
                    "one_rep_maxes",
                    "max_history",
                    "training_analysis",
                    "exercise_options",
                    "preview_program",
                    "preview_set_changes",
                    "preview_document",
                    "preview_comment",
                    SUMMARY);
    private static final int MAX_DAYS = 90;
    private static final int UPCOMING_DAYS = 7;
    private static final int INBOX_LIMIT = 20;
    private static final int MAX_TEXT = 500;
    private static final String UNNAMED = "Подопечный";
    private final AccessPolicy access;
    private final CoachRosterService roster;
    private final CoachInboxService inbox;
    private final CoachTaskService tasks;
    private final WebReadService reads;
    private final CoachCalendar calendar;
    private final McpActions actions;
    private final ObjectMapper json;

    McpCoach(
            AccessPolicy access,
            CoachRosterService roster,
            CoachInboxService inbox,
            CoachTaskService tasks,
            WebReadService reads,
            CoachCalendar calendar,
            McpActions actions,
            ObjectMapper json) {
        this.access = access;
        this.roster = roster;
        this.inbox = inbox;
        this.tasks = tasks;
        this.reads = reads;
        this.calendar = calendar;
        this.actions = actions;
        this.json = json;
    }

    /**
     * Чьи данные у вызова: {@code null} — свои, иначе активный подопечный, которого тренер вправе читать. Чужой
     * или бывший подопечный, как и {@code athleteId} у инструмента без него, — ошибка.
     */
    UUID owner(UUID caller, String tool, JsonNode args) {
        if (!args.has(ATHLETE_ID)) return null;
        if (!ATHLETE_TOOLS.contains(tool) || !args.get(ATHLETE_ID).isString())
            throw new IllegalArgumentException();
        var athlete = UUID.fromString(args.get(ATHLETE_ID).asString());
        if (athlete.equals(caller)) return null;
        if (!access.canRead(caller, athlete, AggregateType.PROGRAM))
            throw new IllegalArgumentException();
        return athlete;
    }

    /** Аргументы без {@code athleteId}: по ним проверяется схема инструмента. */
    static JsonNode withoutAthlete(JsonNode args) {
        if (!args.isObject() || !args.has(ATHLETE_ID)) return args;
        var copy = (ObjectNode) args.deepCopy();
        copy.remove(ATHLETE_ID);
        return copy;
    }

    /** Аргументы правки за подопечного: id и имя попадают в предпросмотр, чтобы было видно, чья это правка. */
    JsonNode forAthlete(UUID caller, UUID owner, JsonNode args) {
        if (owner == null) return args;
        return ((ObjectNode) args.deepCopy())
                .put(ATHLETE_ID, owner.toString())
                .put(ATHLETE_NAME, name(caller, owner));
    }

    /** Имя подопечного, как в списке тренера; без имени в профиле — «Подопечный». */
    String name(UUID coach, UUID athlete) {
        return roster.list(coach).stream()
                .filter(row -> row.athleteId().equals(athlete))
                .findFirst()
                .map(McpCoach::name)
                .orElseThrow(IllegalArgumentException::new);
    }

    private static String name(AthleteRow row) {
        return row.name() == null || row.name().isBlank() ? UNNAMED : row.name();
    }

    /** Все подопечные кратко: последняя тренировка, план и пропуски за две недели, что ждёт внимания. */
    Object athletes(UUID coach) {
        var today = calendar.today();
        var list = json.createArrayNode();
        for (var row : roster.list(coach)) {
            var item =
                    list.addObject()
                            .put(ATHLETE_ID, row.athleteId().toString())
                            .put("name", name(row));
            if (row.workoutId() != null) last(item.putObject("lastWorkout"), row);
            if (row.planUntil() != null) item.put("planUntil", row.planUntil().toString());
            programs(item.putArray("activePrograms"), coach, row.athleteId());
            counts(
                    item.putObject("last" + RECENT_DAYS + "Days"),
                    reads.timeline(coach, row.athleteId(), today.minusDays(RECENT_DAYS - 1), today),
                    today);
            item.set("unseen", json.valueToTree(row.unseen()));
            item.put("openTasks", row.openTasks()).put("overdueTasks", row.overdueTasks());
        }
        return json.createObjectNode().put("today", today.toString()).set("athletes", list);
    }

    private void last(ObjectNode node, AthleteRow row) {
        node.put("workoutId", row.workoutId().toString())
                .put("date", row.workoutDate().toString())
                .put("title", row.workoutTitle());
        facts(node, row.workoutFacts());
    }

    private void facts(ObjectNode node, WorkoutFacts facts) {
        if (facts == null) return;
        node.put("plannedSets", facts.plannedSets())
                .put("doneSets", facts.doneSets())
                .put("quality", facts.quality())
                .put("hasComment", facts.hasComment());
        if (facts.record() != null) node.set("record", json.valueToTree(facts.record()));
    }

    private void programs(ArrayNode target, UUID coach, UUID athlete) {
        for (ProgramSummary program : reads.programs(coach, athlete).programs()) {
            if (!ACTIVE.equals(program.status())) continue;
            var item =
                    target.addObject()
                            .put("programId", program.id().toString())
                            .put("name", program.name())
                            .put("byCoach", coach.equals(program.authorId()));
            if (program.startDate() != null) item.put("startDate", program.startDate().toString());
            if (program.endDate() != null) item.put("endDate", program.endDate().toString());
        }
    }

    private void counts(ObjectNode node, com.sizylift.backend.web.dto.WebDtos.TimelineResponse timeline,
                        LocalDate today) {
        var past = timeline.planned().stream().filter(p -> !p.scheduledDate().isAfter(today)).toList();
        node.put("planned", past.size())
                .put("done", past.stream().filter(p -> p.workoutId() != null).count())
                .put("missed", past.stream().filter(p -> missed(p, today)).count())
                .put("workouts", timeline.workouts().size());
    }

    private static boolean missed(PlannedSummary planned, LocalDate today) {
        return planned.workoutId() == null
                && (planned.skipped() || planned.scheduledDate().isBefore(today));
    }

    /**
     * Подробная сводка по подопечному за {@code days} дней: цель, активные программы, тренировки с фактом, заменами
     * и комментариями, пропуски, ближайший план, непросмотренные «Входящие» и открытые задачи.
     */
    Object summary(UUID coach, UUID athlete, int days) {
        if (athlete == null || days < 1 || days > MAX_DAYS) throw new IllegalArgumentException();
        var today = calendar.today();
        var from = today.minusDays(days - 1);
        var result =
                json.createObjectNode()
                        .put(ATHLETE_ID, athlete.toString())
                        .put("name", name(coach, athlete))
                        .put("from", from.toString())
                        .put("to", today.toString());
        goals(result, coach, athlete);
        programs(result.putArray("activePrograms"), coach, athlete);
        var timeline = reads.timeline(coach, athlete, from, today.plusDays(UPCOMING_DAYS));
        counts(result.putObject("adherence"), timeline, today);
        var workouts = result.putArray("workouts");
        timeline.workouts().stream()
                .filter(w -> !w.workoutDate().isAfter(today))
                .forEach(w -> workouts.add(workout(coach, athlete, w)));
        var missed = result.putArray("missed");
        var upcoming = result.putArray("upcoming");
        for (var planned : timeline.planned()) {
            if (missed(planned, today)) missed.add(plan(planned));
            else if (planned.workoutId() == null && !planned.scheduledDate().isBefore(today))
                upcoming.add(plan(planned));
        }
        events(result.putArray("unseenEvents"), coach, athlete);
        var open = result.putArray("openTasks");
        tasks.list(coach, athlete, CoachTaskService.Status.OPEN)
                .tasks()
                .forEach(
                        task -> {
                            var item = open.addObject().put("text", task.text());
                            if (task.dueOn() != null) item.put("dueOn", task.dueOn().toString());
                        });
        return result;
    }

    private void goals(ObjectNode result, UUID coach, UUID athlete) {
        var profile = reads.profile(coach, athlete).profile();
        if (profile == null
                || !(profile.payload() instanceof AthleteProfilePayloadV1 payload)) return;
        ObjectNode data = json.valueToTree(payload);
        data.retain(Set.of("goals", "goalDeadline", "sportDirections", "schedule"));
        result.set("profile", data);
    }

    private ObjectNode plan(PlannedSummary planned) {
        var node =
                json.createObjectNode()
                        .put("plannedWorkoutId", planned.id().toString())
                        .put("date", planned.scheduledDate().toString())
                        .put("title", planned.title());
        if (planned.skipped()) node.put("skippedByAthlete", true);
        return node;
    }

    /** Тренировка: оценка, сколько подходов плана сделано, замены упражнений, рекорды и комментарии. */
    private ObjectNode workout(UUID coach, UUID athlete, WorkoutSummary summary) {
        var response = reads.workout(coach, athlete, summary.id());
        var workout = response.workout();
        var node =
                json.createObjectNode()
                        .put("workoutId", summary.id().toString())
                        .put("date", summary.workoutDate().toString())
                        .put("title", summary.title())
                        .put("quality", summary.quality())
                        .put("byPlan", summary.plannedWorkoutId() != null)
                        .put("records", summary.recordCount());
        int planned = workout.planSetSnapshots().size();
        long linked =
                workout.planSetSnapshots().stream().filter(s -> s.actualSetId() != null).count();
        if (planned > 0) node.put("plannedSets", planned).put("linkedSets", linked);
        long done =
                workout.blocks().stream()
                        .flatMap(b -> b.exercises().stream())
                        .flatMap(e -> e.sets().stream())
                        .filter(s -> "completed".equals(s.completionStatus()))
                        .count();
        node.put("doneSets", done);
        var swaps = node.putArray("substitutions");
        workout.blocks().stream()
                .flatMap(b -> b.exercises().stream())
                .filter(e -> !e.exerciseId().equals(e.originalExerciseId()))
                .forEach(
                        e ->
                                swaps.addObject()
                                        .put("planned", e.originalExerciseName())
                                        .put("performed", e.exerciseName()));
        var comments = node.putArray("comments");
        for (var comment : response.comments()) {
            if (!(comment.payload() instanceof WorkoutCommentPayloadV1 text) || text.text().isBlank())
                continue;
            comments.addObject()
                    .put("from", comment.authorId() == null ? "athlete" : "coach")
                    .put("text", clip(text.text()));
        }
        return node;
    }

    private void events(ArrayNode target, UUID coach, UUID athlete) {
        for (var event : inbox.inbox(coach, athlete, true, null, null, INBOX_LIMIT).events()) {
            var item = target.addObject().put("kind", event.kind());
            if (event.subjectDate() != null) item.put("date", event.subjectDate().toString());
            if (event.title() != null) item.put("title", event.title());
            if (event.comment() != null) item.put("comment", clip(event.comment()));
        }
    }

    private static String clip(String text) {
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) + "…" : text;
    }

    /** Комментарий к выполненной тренировке: ответ подопечному или своя заметка к тренировке. */
    Object comment(UUID caller, UUID owner, JsonNode args) {
        var workoutId = McpDiary.id(args, "workoutId");
        var workout = reads.workout(caller, owner, workoutId).workout();
        var now = calendar.now();
        var payload = new WorkoutCommentPayloadV1(workoutId, args.get("text").asString(), now, now);
        var details =
                ((ObjectNode) args.deepCopy())
                        .put("workoutDate", workout.workoutDate().toString())
                        .put("workoutTitle", workout.title());
        var key = UUID.randomUUID();
        return actions.stage(
                caller,
                key,
                "preview_comment",
                details,
                new Item(
                        AggregateType.WORKOUT_COMMENT,
                        UUID.randomUUID(),
                        owner,
                        0,
                        now,
                        "mcp-" + key,
                        1,
                        1,
                        false,
                        json.valueToTree(payload)));
    }
}
