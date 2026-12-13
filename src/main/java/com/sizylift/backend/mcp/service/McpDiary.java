package com.sizylift.backend.mcp.service;

import com.sizylift.backend.web.service.WebReadService;
import com.sizylift.backend.web.dto.WebDtos.*;
import java.util.Map;
import java.util.UUID;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.math.BigDecimal;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class McpDiary {
    private static final int SEARCH_LIMIT = 30;
    private static final Set<String> PRIVATE_FIELDS = Set.of("authorId", "ownerId", "actualComment",
            "planComment", "note", "description", "averageHeartRateBpm", "maximumHeartRateBpm",
            "techniqueVideoId", "loadPlan");
    private final WebReadService reads;
    private final McpChanges changes;
    private final ObjectMapper json;

    McpDiary(WebReadService reads, McpChanges changes, ObjectMapper json) {
        this.reads = reads;
        this.changes = changes;
        this.json = json;
    }

    public Object call(UUID user, String name, JsonNode args, boolean write) {
        McpTools.validate(name, args, write);
        return switch (name) {
            case "training_profile" -> profile(user);
            case "list_programs" -> publicFields(reads.programs(user, null).programs());
            case "get_program" -> program(user, args);
            case "calendar" -> publicFields(reads.timeline(user, null,
                    LocalDate.parse(args.get("from").asString()), LocalDate.parse(args.get("to").asString())));
            case "get_workout" -> publicFields(reads.workout(user, null, id(args, "workoutId")).workout());
            case "search_exercises" -> search(user, args.get("query").asString().toLowerCase(Locale.ROOT));
            case "exercise_progress" -> progress(user, id(args, "exerciseId"), args.get("offset").asInt());
            case "one_rep_maxes" -> reads.oneRepMaxes(user, null).oneRepMaxes();
            case "apply_changes" -> changes.apply(user, id(args, "previewId"));
            default -> changes.preview(user, name, args);
        };
    }

    static UUID id(JsonNode node, String key) {
        return UUID.fromString(node.get(key).asString());
    }

    private Object profile(UUID user) {
        var profile = reads.profile(user, null).profile();
        if (profile == null) return Map.of();
        ObjectNode data = json.valueToTree(profile.payload());
        data.retain(Set.of("trainingStartedOn", "sportDirections", "goals", "goalDeadline",
                "equipmentNotes", "exercisePreferences", "schedule"));
        return data;
    }

    private Object program(UUID user, JsonNode args) {
        var plan = reads.program(user, null, id(args, "programId"));
        int week = args.get("week").asInt();
        if (week == 0) return publicFields(plan);
        var weeks = plan.program().cycles().stream().flatMap(c -> c.weeks().stream()).toList();
        if (week > weeks.size()) throw new IllegalArgumentException();
        return publicFields(Map.of("revision", plan.revision(), "week", weeks.get(week - 1)));
    }

    private Object search(UUID user, String query) {
        return reads.catalog(user, null).exercises().stream()
                .filter(e -> e.name().toLowerCase(Locale.ROOT).contains(query)).limit(SEARCH_LIMIT)
                .map(e -> Map.of("exerciseId", e.id(), "name", e.name(), "resultType", e.resultType())).toList();
    }

    private Object progress(UUID user, UUID exercise, int offset) {
        if (offset > WebReadService.MAX_HISTORY_OFFSET) throw new IllegalArgumentException();
        return reads.history(user, null, exercise, WebReadService.MAX_HISTORY_LIMIT, offset).entries().stream()
                .map(entry -> Map.of("session", entry, "volumeKg", volume(entry))).toList();
    }

    private BigDecimal volume(HistoryEntry entry) {
        return entry.sets().stream().filter(s -> !"warmup".equals(s.setType()))
                .filter(s -> s.weightGrams() != null && s.repetitions() != null)
                .map(s -> BigDecimal.valueOf((long) s.weightGrams() * s.repetitions(), 3))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private JsonNode publicFields(Object value) {
        JsonNode node = json.valueToTree(value);
        redact(node);
        return node;
    }

    private void redact(JsonNode node) {
        if (node instanceof ObjectNode object) object.remove(PRIVATE_FIELDS);
        if (node.isContainer()) node.forEach(this::redact);
    }
}
