package com.sizylift.backend.mcp.service;

import static com.sizylift.backend.mcp.service.McpDiary.id;

import com.sizylift.backend.mcp.repository.ActionRepository;
import com.sizylift.backend.publication.dto.payload.*;
import com.sizylift.backend.publication.service.PayloadParser;
import com.sizylift.backend.web.dto.WebDtos.CatalogExercise;
import com.sizylift.backend.web.repository.DiaryReadRepository;
import com.sizylift.backend.web.service.WebReadService;

import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DiaryEditor {
    private static final Set<String> LOCKED =
            Set.of(
                    "id",
                    "position",
                    "updatedAt",
                    "sourceProgramId",
                    "techniqueVideoId",
                    "recordEvents",
                    "planSetSnapshots",
                    "averageHeartRateBpm",
                    "maximumHeartRateBpm",
                    "originalExerciseId",
                    "originalExerciseName",
                    "loadPlan",
                    "slot",
                    "exerciseName",
                    "exerciseShortName");
    private static final String PROGRAM = "program";
    private static final List<String> LEVELS =
            List.of("cycles", "weeks", "workouts", "blocks", "exercises", "sets");
    private final ObjectMapper json;
    private final PayloadParser parser;
    private final WebReadService reads;
    private final ActionRepository db;
    private final DiaryReadRepository diary;
    private final McpActions actions;
    private final Clock clock;

    DiaryEditor(
            ObjectMapper json,
            PayloadParser parser,
            WebReadService reads,
            ActionRepository db,
            DiaryReadRepository diary,
            McpActions actions,
            Clock clock) {
        this.json = json;
        this.parser = parser;
        this.reads = reads;
        this.db = db;
        this.diary = diary;
        this.actions = actions;
        this.clock = clock;
    }

    String guide() {
        return """
        preview_document: kind program/workout/live/exercise. Создание: document без id и position,
        индексы с нуля. Даты YYYY-MM-DD, время ISO с зоной. Идентификаторы упражнений из search_exercises.
        program: name,startDate,status draft|active,cycles[{name,weeks[{number,startDate,endDate,
        workouts[{title,workoutDate,blocks}]}]}]. Блок: blockType single|group|circuit|interval|free,
        groupLabel superset|triset|giant_set для group, exercises[{exerciseId,planComment?,sets}].
        Плановый подход: setType (working по умолчанию),targetWeightGrams,repetitions,repetitionsMax?,
        targetRpeTenths?,targetPercentOneRmTenths? (725=72.5%),durationMs?,targetDistanceM?,restMs?,note?.
        workout: workoutDate,title,startedAt,completedAt,quality bad|okay|great,blocks как выше.
        Для факта по программе добавь plannedWorkoutId и sourcePlannedSetId в подходах.
        Факт: actualComment у упражнения, weightGrams,repetitions,rpeTenths (50..100 шаг 5),durationMs,
        distanceM,note,completionStatus completed|skipped|pending у подхода. live без completedAt и quality.
        exercise: name,resultType weight_reps|added_weight_reps|reps|duration|distance_time|free,
        movementCategoryId?,muscles[{muscleGroupId,role primary|secondary}],equipmentIds[].
        Изменение: kind,id,revision и operations, без document. Пути относительно корня программы/тренировки.
        Примеры: [{"op":"replace","path":"/status","value":"active"},
        {"op":"add","path":"/cycles/0/weeks/0/workouts/0/blocks/0/exercises/0/sets/-","value":{"repetitions":6}},
        {"op":"remove","path":"/cycles/0/weeks/0/workouts/0/blocks/1"},
        {"op":"move","from":"/blocks/1","path":"/blocks/0"}].
        Копия программы: copy=true, id,revision и необязательно operations. Копия всегда черновик.
        """;
    }

    Object goals(UUID user, JsonNode input) {
        var current = reads.profile(user, null).profile();
        if (current == null || current.revision() != input.get("revision").asLong())
            throw new IllegalArgumentException();
        ObjectNode data = json.valueToTree(current.payload());
        data.set("goals", input.get("goals"));
        if (input.has("goalDeadline")) data.set("goalDeadline", input.get("goalDeadline"));
        data.put("updatedAt", clock.instant().toString());
        check(data, AthleteProfilePayloadV1.class);
        return actions.preview(
                user,
                "preview_goals",
                input,
                "athlete_profile",
                current.id(),
                null,
                current.revision(),
                false,
                data);
    }

    /** {@code owner} — подопечный: тренер правит только программы, свои или их копии. */
    Object preview(UUID user, UUID owner, JsonNode input) {
        String kind = input.get("kind").asString();
        if (owner != null && !kind.equals(PROGRAM)) throw new IllegalArgumentException();
        boolean create = !input.has("id");
        boolean copy = input.path("copy").asBoolean(false);
        if (copy && (create || !kind.equals(PROGRAM))
                || create != input.has("document")
                || create == input.has("revision")
                || !create && !copy && !input.has("operations")
                || create && input.has("operations")) throw new IllegalArgumentException();
        long revision = input.path("revision").asLong(0);
        UUID target = create ? UUID.randomUUID() : id(input, "id");
        ObjectNode doc;
        if (create) {
            rejectLocked(input.get("document"));
            doc = (ObjectNode) input.get("document").deepCopy();
        } else {
            doc = load(user, owner, kind, target, revision, !copy);
            if (input.has("operations"))
                for (var operation : input.get("operations")) patch(doc, operation);
        }
        if (copy) {
            doc.remove("sourceProgramId");
            doc.put("status", "draft");
            target = UUID.randomUUID();
            revision = 0;
        }
        normalize(user, owner, kind, doc, copy, create);
        var details = (ObjectNode) input.deepCopy();
        if (create) {
            details.set("document", doc.deepCopy());
            ((ObjectNode) details.get("document"))
                    .remove(Set.of("recordEvents", "planSetSnapshots"));
        }
        return actions.preview(
                user, "preview_document", details, kind, target, owner, revision, false, doc);
    }

    Object finish(UUID user, JsonNode input) {
        var key = id(input, "id");
        var doc = load(user, null, "live", key, input.get("revision").asLong(), false);
        doc.set("completedAt", input.get("completedAt"));
        doc.set("quality", input.get("quality"));
        normalize(user, null, "workout", doc, false, true);
        var details = (ObjectNode) input.deepCopy();
        details.set("workout", doc);
        return actions.preview(
                user, McpActions.FINISH, details, "workout", key, null, 0, false, doc);
    }

    /**
     * Документ показанной ревизии. Программу подопечного тренер меняет, только если сам её написал
     * ({@code edit}); копировать можно любую.
     */
    private ObjectNode load(
            UUID user, UUID owner, String kind, UUID target, long revision, boolean edit) {
        if (revision <= 0) throw new IllegalArgumentException();
        switch (kind) {
            case PROGRAM -> {
                var response = reads.program(user, owner, target);
                if (owner != null && edit && !user.equals(response.authorId()))
                    throw new IllegalArgumentException();
                if (revision == response.revision()) return json.valueToTree(response.program());
            }
            case "workout" -> {
                var response = reads.workout(user, null, target);
                if (revision == response.revision()) return json.valueToTree(response.workout());
            }
            case "live" -> {
                var entry = db.entry(user, kind, target).orElseThrow(IllegalArgumentException::new);
                if (entry.revision() == revision && entry.payload() != null)
                    return (ObjectNode) entry.payload();
            }
            default -> throw new IllegalArgumentException();
        }
        throw new IllegalArgumentException();
    }

    private void rejectLocked(JsonNode node) {
        if (node == null) throw new IllegalArgumentException();
        if (node.isObject() && !Collections.disjoint(node.propertyNames(), LOCKED))
            throw new IllegalArgumentException();
        if (node.isContainer()) node.forEach(this::rejectLocked);
    }

    private void patch(ObjectNode doc, JsonNode op) {
        String action = op.path("op").asString("");
        String path = op.path("path").asString("");
        int slash = path.lastIndexOf('/');
        if (!path.startsWith("/") || slash < 0 || path.contains("~"))
            throw new IllegalArgumentException();
        String key = path.substring(slash + 1);
        for (String token : path.split("/"))
            if (LOCKED.contains(token)
                    || token.equals("plannedWorkoutId")
                    || token.equals("sourcePlannedSetId")) throw new IllegalArgumentException();
        var parent = doc.at(path.substring(0, slash));
        JsonNode value = op.get("value");
        if ("move".equals(action)) {
            var from = op.path("from").asString("");
            if (from.lastIndexOf('/') != slash
                    || !from.startsWith(path.substring(0, slash + 1))
                    || !(parent instanceof ArrayNode array)) throw new IllegalArgumentException();
            value = array.remove(index(from.substring(slash + 1), array.size(), false));
            action = "add";
        } else if (!"remove".equals(action)) rejectLocked(value);
        if (parent instanceof ArrayNode array) {
            int pos = index(key, array.size(), action.equals("add"));
            switch (action) {
                case "add" -> array.insert(pos, value);
                case "remove" -> array.remove(pos);
                case "replace" -> array.set(pos, value);
                default -> throw new IllegalArgumentException();
            }
        } else if (parent instanceof ObjectNode object) {
            switch (action) {
                case "add", "replace" -> object.set(key, value);
                case "remove" -> {
                    if (object.remove(key) == null) throw new IllegalArgumentException();
                }
                default -> throw new IllegalArgumentException();
            }
        } else throw new IllegalArgumentException();
    }

    private int index(String value, int size, boolean add) {
        int i = add && value.equals("-") ? size : Integer.parseInt(value);
        if (i < 0 || i >= size + (add ? 1 : 0)) throw new IllegalArgumentException();
        return i;
    }

    private void normalize(
            UUID user, UUID owner, String kind, ObjectNode doc, boolean copy, boolean create) {
        doc.put("updatedAt", clock.instant().toString());
        if (kind.equals("exercise")) {
            if (!doc.has("isSbd")) doc.put("isSbd", false);
            if (doc.has("muscles") && !doc.get("muscles").isArray()
                    || doc.has("equipmentIds") && !doc.get("equipmentIds").isArray())
                throw new IllegalArgumentException();
            doc.withArray("muscles");
            doc.withArray("equipmentIds");
            check(doc, ExercisePayloadV1.class);
            return;
        }
        var catalog =
                reads.catalog(user, owner).exercises().stream()
                        .collect(Collectors.toMap(CatalogExercise::id, e -> e));
        boolean plan = kind.equals(PROGRAM);
        normalizeRows(doc, plan ? 0 : 3, plan, copy, catalog);
        if (plan) {
            check(doc, ProgramPayloadV1.class);
            return;
        }
        doc.withArray("planSetSnapshots");
        doc.withArray("recordEvents");
        if (kind.equals("live")) {
            var trial = doc.deepCopy();
            if (!trial.hasNonNull("startedAt") || trial.has("completedAt") || trial.has("quality"))
                throw new IllegalArgumentException();
            trial.set("completedAt", trial.get("startedAt"));
            trial.put("quality", "okay");
            check(trial, WorkoutPayloadV1.class);
            return;
        }
        if (create && doc.hasNonNull("plannedWorkoutId")) snapshots(user, doc);
        check(doc, WorkoutPayloadV1.class);
        if (Instant.parse(doc.get("completedAt").asString())
                .isBefore(Instant.parse(doc.get("startedAt").asString())))
            throw new IllegalArgumentException();
        var ids = new HashSet<String>();
        for (var array : doc.findValues("sets"))
            for (var set : array) {
                ids.add(set.get("id").asString());
                if ("pending".equals(set.path("completionStatus").asString("")))
                    throw new IllegalArgumentException();
            }
        for (var event : doc.get("recordEvents"))
            if (!ids.contains(event.get("actualSetId").asString()))
                throw new IllegalArgumentException();
    }

    private <T> void check(ObjectNode doc, Class<T> type) {
        var normalized = json.valueToTree(parser.parse(doc, type));
        knownFields(doc, normalized);
    }

    private void knownFields(JsonNode input, JsonNode normalized) {
        if (input.isObject()) {
            for (var field : input.properties()) {
                if (!normalized.has(field.getKey()) && !field.getValue().isNull())
                    throw new IllegalArgumentException();
                var stored = normalized.path(field.getKey());
                if (stored.isIntegralNumber()
                        && (!field.getValue().isIntegralNumber()
                                || !field.getValue().canConvertToLong()
                                || field.getValue().asLong() != stored.asLong()))
                    throw new IllegalArgumentException();
                if (field.getValue().isContainer())
                    knownFields(field.getValue(), normalized.path(field.getKey()));
            }
        } else if (input.isArray()) {
            for (int i = 0; i < input.size(); i++) knownFields(input.get(i), normalized.path(i));
        }
    }

    private void normalizeRows(
            ObjectNode parent,
            int level,
            boolean plan,
            boolean copy,
            Map<UUID, CatalogExercise> catalog) {
        String field = LEVELS.get(level);
        if (!(parent.get(field) instanceof ArrayNode rows)) throw new IllegalArgumentException();
        int position = 0;
        for (var element : rows) {
            if (!(element instanceof ObjectNode row)) throw new IllegalArgumentException();
            if (copy || !row.hasNonNull("id")) row.put("id", UUID.randomUUID().toString());
            row.put("position", position++);
            if (field.equals("exercises")) {
                var exercise = catalog.get(id(row, "exerciseId"));
                if (exercise == null) throw new IllegalArgumentException();
                row.put("exerciseName", exercise.name()).put("resultType", exercise.resultType());
                if (!plan && !row.hasNonNull("originalExerciseId"))
                    row.put("originalExerciseId", exercise.id().toString())
                            .put("originalExerciseName", exercise.name());
            }
            if (field.equals("sets")) {
                if (!row.has("setType")) row.put("setType", "working");
                if (!plan && !row.has("completionStatus")) row.put("completionStatus", "completed");
            } else normalizeRows(row, level + 1, plan, copy, catalog);
        }
    }

    private void snapshots(UUID user, ObjectNode doc) {
        var planned = id(doc, "plannedWorkoutId");
        var target = diary.skipTarget(user, planned).orElseThrow(IllegalArgumentException::new);
        if (target.programId() == null || target.skipped()) throw new IllegalArgumentException();
        var plan = reads.program(user, null, target.programId()).program();
        var session =
                plan.cycles().stream()
                        .flatMap(c -> c.weeks().stream())
                        .flatMap(w -> w.workouts().stream())
                        .filter(w -> w.id().equals(planned))
                        .findFirst()
                        .orElseThrow(IllegalArgumentException::new);
        var links = new HashMap<UUID, UUID>();
        for (var sets : doc.findValues("sets"))
            for (var set : sets)
                if (set.hasNonNull("sourcePlannedSetId"))
                    if (links.put(id(set, "sourcePlannedSetId"), id(set, "id")) != null)
                        throw new IllegalArgumentException();
        var snapshots = doc.putArray("planSetSnapshots");
        for (var block : session.blocks())
            for (var exercise : block.exercises())
                for (var set : exercise.sets()) {
                    var actual = links.remove(set.id());
                    snapshots.add(
                            json.valueToTree(
                                    new WorkoutPayloadV1.PlanSetSnapshot(
                                            UUID.randomUUID(),
                                            actual,
                                            exercise.id(),
                                            set.id(),
                                            set.position(),
                                            exercise.resultType(),
                                            set.setType(),
                                            set.targetWeightGrams(),
                                            set.repetitions(),
                                            set.durationMs(),
                                            set.targetDistanceM(),
                                            set.targetRpeTenths(),
                                            set.restMs(),
                                            set.note(),
                                            set.repetitionsMax())));
                }
        if (!links.isEmpty()) throw new IllegalArgumentException();
    }
}
