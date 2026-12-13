package com.sizylift.backend.mcp.service;

import com.sizylift.backend.publication.dto.ItemStatus;
import com.sizylift.backend.publication.dto.payload.ProgramPayloadV1;
import com.sizylift.backend.publication.dto.payload.WorkoutPayloadV1;
import com.sizylift.backend.publication.service.AggregateType;
import com.sizylift.backend.publication.service.PayloadParser;
import com.sizylift.backend.sync.dto.SyncPushRequest.Item;
import com.sizylift.backend.sync.service.SyncPushService;
import com.sizylift.backend.web.service.WebReadService;
import com.sizylift.backend.web.repository.DiaryReadRepository;
import com.sizylift.backend.publication.dto.payload.WorkoutReschedulePayloadV1;
import com.sizylift.backend.web.dto.WebDtos.CatalogExercise;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.sizylift.backend.mcp.service.McpDiary.id;

@Service
public class McpChanges {
    private static final int MAX_PENDING = 64;
    private static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final int MAX_BYTES = 512 * 1024;
    private static final Set<String> STRENGTH = Set.of("weight_reps", "added_weight_reps", "reps");
    private final Map<UUID, Draft> pending = new LinkedHashMap<>();
    private final WebReadService reads;
    private final SyncPushService sync;
    private final PayloadParser parser;
    private final ObjectMapper json;
    private final DiaryReadRepository diary;
    private final Clock clock;

    McpChanges(WebReadService reads, SyncPushService sync, PayloadParser parser, ObjectMapper json,
               DiaryReadRepository diary, Clock clock) {
        this.diary = diary;
        this.clock = clock;
        this.reads = reads;
        this.sync = sync;
        this.parser = parser;
        this.json = json;
    }

    private record Draft(UUID user, Instant expires, Item item) {}

    Object preview(UUID user, String name, JsonNode args) {
        var now = clock.instant();
        var key = UUID.randomUUID();
        if ("preview_reschedule".equals(name)) {
            var id = id(args, "plannedId");
            var target = diary.skipTarget(user, id).orElseThrow(IllegalArgumentException::new);
            if (target.skipped() || !target.scheduledDate().equals(LocalDate.parse(args.get("from").asString())))
                throw new IllegalArgumentException();
            var payload = new WorkoutReschedulePayloadV1(target.programId(), LocalDate.parse(args.get("to").asString()), now);
            return remember(user, key, name, args, new Item(AggregateType.WORKOUT_RESCHEDULE, id, null,
                    target.revision(), now, "mcp-" + key, 1, 1, false, json.valueToTree(payload)));
        }
        var edit = name.equals("preview_set_changes");
        var workout = name.equals("preview_workout");
        var type = workout ? AggregateType.WORKOUT : AggregateType.PROGRAM;
        var target = edit ? id(args, "programId") : UUID.randomUUID();
        var revision = edit ? args.get("revision").asLong() : 0;
        var details = args.deepCopy();
        var payload = edit ? edit(user, target, revision, details)
                : create(user, workout, details);
        payload.put("updatedAt", now.toString());
        if (json.writeValueAsBytes(payload).length > MAX_BYTES) throw new IllegalArgumentException();
        if (workout) parser.parse(payload, WorkoutPayloadV1.class);
        else parser.parse(payload, ProgramPayloadV1.class);
        var item = new Item(type, target, null, revision, now, "mcp-" + key, 1, 1, false, payload);
        return remember(user, key, name, details, item);
    }

    private Object remember(UUID user, UUID key, String name, JsonNode details, Item item) {
        var now = clock.instant();
        var expires = now.plus(LIFETIME);
        synchronized (pending) {
            pending.values().removeIf(d -> !d.expires.isAfter(now));
            if (pending.size() >= MAX_PENDING) pending.remove(pending.keySet().iterator().next());
            pending.put(key, new Draft(user, expires, item));
        }
        return Map.of("previewId", key, "expires", expires, "action", name, "details", details, "saved", false);
    }

    Object apply(UUID user, UUID key) {
        Draft draft;
        synchronized (pending) {
            draft = pending.get(key);
            if (draft == null || !draft.user.equals(user)) throw new IllegalArgumentException();
            pending.remove(key);
        }
        if (!draft.expires.isAfter(clock.instant())) throw new IllegalArgumentException();
        if (AggregateType.WORKOUT_RESCHEDULE.equals(draft.item.type())
                && diary.skipTarget(user, draft.item.id()).filter(t -> !t.skipped()
                && Objects.equals(t.programId(), draft.item.payload().hasNonNull("programId")
                        ? id(draft.item.payload(), "programId") : null)).isEmpty()) throw new IllegalArgumentException();
        var result = sync.pushIfUnchanged(user, draft.item);
        if (result.status() != ItemStatus.ACCEPTED) throw new IllegalArgumentException();
        return result;
    }

    private ObjectNode edit(UUID user, UUID target, long revision, JsonNode details) {
        var plan = reads.program(user, null, target);
        if (plan.revision() != revision) throw new IllegalArgumentException();
        ObjectNode payload = json.valueToTree(plan.program());
        var edits = new HashMap<UUID, ObjectNode>();
        for (var change : details.get("changes")) {
            if (edits.put(id(change, "setId"), (ObjectNode) change) != null) throw new IllegalArgumentException();
        }
        for (var exercise : payload.findValues("exercises")) {
            for (var row : exercise) {
                for (var set : row.get("sets")) {
                    var change = edits.remove(id(set, "id"));
                    if (change != null) adjust(row, (ObjectNode) set, change);
                }
            }
        }
        if (!edits.isEmpty()) throw new IllegalArgumentException();
        return payload;
    }

    private void adjust(JsonNode row, ObjectNode set, ObjectNode change) {
        if (row.hasNonNull("loadPlan") || set.hasNonNull("targetCalculation")
                || set.hasNonNull("targetPercentOneRmTenths") || set.hasNonNull("repetitionsMax")
                || set.path("targetRpeAuto").asBoolean(false)) throw new IllegalArgumentException();
        validateSet(row.get("resultType").asString(), change);
        change.put("exerciseName", row.get("exerciseName").asString());
        change.set("previousWeightGrams", set.get("targetWeightGrams"));
        change.set("previousRepetitions", set.get("repetitions"));
        set.set("repetitions", change.get("repetitions"));
        if (!"reps".equals(row.get("resultType").asString())) set.set("targetWeightGrams", change.get("weightGrams"));
    }

    private ObjectNode create(UUID user, boolean workout, JsonNode details) {
        var catalog = reads.catalog(user, null).exercises().stream().collect(Collectors.toMap(CatalogExercise::id, e -> e));
        if (workout) {
            var start = Instant.parse(details.get("startedAt").asString());
            var end = Instant.parse(details.get("completedAt").asString());
            if (end.isBefore(start)) throw new IllegalArgumentException();
            var session = session(details.get("session"), catalog, true);
            session.remove("id");
            session.remove("position");
            session.put("startedAt", start.toString()).put("completedAt", end.toString())
                    .put("quality", details.get("quality").asString());
            session.putArray("planSetSnapshots");
            session.putArray("recordEvents");
            return session;
        }
        var sessions = details.get("sessions");
        var start = LocalDate.parse(sessions.get(0).get("date").asString());
        var plan = json.createObjectNode().put("name", details.get("name").asString())
                .put("status", "draft").put("startDate", start.toString());
        var weeks = plan.putArray("cycles").addObject().put("id", UUID.randomUUID().toString())
                .put("position", 0).put("name", "Цикл 1").putArray("weeks");
        var previous = start;
        for (var input : sessions) {
            var date = LocalDate.parse(input.get("date").asString());
            if (date.isBefore(previous) || date.isAfter(start.plusYears(1))) throw new IllegalArgumentException();
            previous = date;
            int index = (int) java.time.temporal.ChronoUnit.WEEKS.between(start, date);
            while (weeks.size() <= index) {
                int pos = weeks.size();
                var weekStart = start.plusWeeks(pos);
                weeks.addObject().put("id", UUID.randomUUID().toString()).put("position", pos)
                        .put("number", pos + 1).put("startDate", weekStart.toString())
                        .put("endDate", weekStart.plusDays(6).toString()).putArray("workouts");
            }
            var workouts = (tools.jackson.databind.node.ArrayNode) weeks.get(index).get("workouts");
            workouts.add(session(input, catalog, false).put("position", workouts.size()));
        }
        return plan;
    }

    private ObjectNode session(JsonNode input, Map<UUID, CatalogExercise> catalog, boolean actual) {
        var session = json.createObjectNode().put("id", UUID.randomUUID().toString())
                .put("title", input.get("title").asString()).put("workoutDate", input.get("date").asString());
        var blocks = session.putArray("blocks");
        for (var exercise : input.get("exercises")) {
            var entry = catalog.get(id(exercise, "exerciseId"));
            if (entry == null) throw new IllegalArgumentException();
            ((ObjectNode) exercise).put("exerciseName", entry.name());
            var row = add(blocks).put("blockType", "single").putArray("exercises").addObject()
                    .put("id", UUID.randomUUID().toString()).put("position", 0)
                    .put("exerciseName", entry.name()).put("exerciseId", entry.id().toString())
                    .put("resultType", entry.resultType());
            if (actual) row.put("originalExerciseId", entry.id().toString()).put("originalExerciseName", entry.name());
            var sets = row.putArray("sets");
            for (var inputSet : exercise.get("sets")) {
                validateSet(entry.resultType(), inputSet);
                var set = add(sets).put("setType", "working").put("repetitions", inputSet.get("repetitions").asInt());
                if (actual) set.put("completionStatus", "completed");
                if (!"reps".equals(entry.resultType()))
                    set.set(actual ? "weightGrams" : "targetWeightGrams", inputSet.get("weightGrams"));
            }
        }
        return session;
    }

    private void validateSet(String type, JsonNode set) {
        if (!STRENGTH.contains(type) || set.get("repetitions").asInt() <= 0
                || "reps".equals(type) && set.get("weightGrams").asInt() != 0) throw new IllegalArgumentException();
    }

    private ObjectNode add(tools.jackson.databind.node.ArrayNode rows) {
        int position = rows.size();
        return rows.addObject().put("id", UUID.randomUUID().toString()).put("position", position);
    }
}
