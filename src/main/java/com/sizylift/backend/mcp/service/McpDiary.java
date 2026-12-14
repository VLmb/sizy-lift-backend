package com.sizylift.backend.mcp.service;

import com.sizylift.backend.mcp.repository.ActionRepository;
import com.sizylift.backend.video.service.VideoService;
import com.sizylift.backend.web.dto.WebDtos.*;
import com.sizylift.backend.web.service.WebReadService;

import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class McpDiary {
    private static final int SEARCH_LIMIT = 30;
    private static final Set<String> PRIVATE_FIELDS =
            Set.of(
                    "authorId",
                    "ownerId",
                    "actualComment",
                    "planComment",
                    "note",
                    "description",
                    "averageHeartRateBpm",
                    "maximumHeartRateBpm",
                    "techniqueVideoId",
                    "loadPlan");
    private final WebReadService reads;
    private final McpChanges changes;
    private final ObjectMapper json;

    private final TrainingAnalytics analytics;
    private final DiaryEditor editor;
    private final McpActions actions;
    private final ActionRepository db;
    private final VideoService videos;

    McpDiary(
            WebReadService reads,
            McpChanges changes,
            ObjectMapper json,
            TrainingAnalytics analytics,
            DiaryEditor editor,
            McpActions actions,
            ActionRepository db,
            VideoService videos) {
        this.analytics = analytics;
        this.editor = editor;
        this.actions = actions;
        this.db = db;
        this.videos = videos;
        this.reads = reads;
        this.changes = changes;
        this.json = json;
    }

    public Object call(UUID user, String name, JsonNode args, boolean write) {
        var access = db.access(user, false);
        if (!access.enabled()) throw new IllegalArgumentException();
        McpTools.validate(name, args, write && access.writable());
        return switch (name) {
            case "training_profile" -> profile(user);
            case "list_programs" -> publicFields(reads.programs(user, null).programs());
            case "get_program" -> program(user, args);
            case "calendar" ->
                    publicFields(
                            reads.timeline(
                                    user,
                                    null,
                                    LocalDate.parse(args.get("from").asString()),
                                    LocalDate.parse(args.get("to").asString())));
            case "get_workout" -> publicFields(reads.workout(user, null, id(args, "workoutId")));
            case "search_exercises" ->
                    search(user, args.get("query").asString().toLowerCase(Locale.ROOT));
            case "exercise_progress" ->
                    progress(user, id(args, "exerciseId"), args.get("offset").asInt());
            case "one_rep_maxes" -> reads.oneRepMaxes(user, null).oneRepMaxes();
            case "apply_changes" -> actions.apply(user, id(args, "previewId"), false);
            case "training_analysis" -> analytics.query(user, args);
            case "max_history" -> reads.oneRepMaxHistory(user, null, id(args, "exerciseId"));
            case "workout_comments" ->
                    publicFields(reads.workout(user, null, id(args, "workoutId")).comments());
            case "my_videos" -> video(user, args, access.videos());
            case "exercise_options" -> options(user, args);
            case "editor_guide" -> editor.guide();
            case "preview_document" -> editor.preview(user, args);
            case "preview_finish_live" -> editor.finish(user, args);
            case "coaching_context" ->
                    db.memory(user, args.get("kind").asString(), args.path("offset").asInt(0));
            case "preview_goals" -> editor.goals(user, args);
            case "preview_memory" -> actions.memory(user, args);
            case "preview_undo" -> actions.undo(user, id(args, "actionId"));
            case "change_history" -> db.history(user, false);
            default -> changes.preview(user, name, args);
        };
    }

    static UUID id(JsonNode node, String key) {
        return UUID.fromString(node.path(key).asString(""));
    }

    private Object video(UUID user, JsonNode args, boolean allowed) {
        if (!allowed) throw new IllegalArgumentException();
        String kind = args.get("kind").asString();
        if (args.has("videoId")) {
            var video = videos.get(user, id(args, "videoId"));
            if (!user.equals(video.ownerId())
                    || !kind.equals(video.kind())
                    || video.videoUrl() == null) throw new IllegalArgumentException();
            return Map.of("url", video.videoUrl(), "expires", video.urlExpiresAt());
        }
        var result =
                videos.list(
                        user,
                        kind,
                        args.path("cursor").asString(null),
                        VideoService.DEFAULT_PAGE_SIZE);
        var page = json.createObjectNode().put("nextCursor", result.nextCursor());
        var items = page.putArray("items");
        result.videos()
                .forEach(
                        v ->
                                items.addObject()
                                        .put("id", v.id().toString())
                                        .put("title", v.title())
                                        .put("exercise", v.exerciseName())
                                        .put("createdAt", v.createdAt().toString())
                                        .put("durationMs", v.durationMs()));
        return page;
    }

    private Object options(UUID user, JsonNode args) {
        var catalog = reads.catalog(user, null);
        if (!args.has("exerciseId"))
            return Map.of(
                    "categories",
                    catalog.categories(),
                    "equipment",
                    catalog.equipment(),
                    "muscles",
                    catalog.muscles());
        var original =
                catalog.exercises().stream()
                        .filter(e -> e.id().equals(id(args, "exerciseId")))
                        .findFirst()
                        .orElseThrow(IllegalArgumentException::new);
        return catalog.exercises().stream()
                .filter(e -> !e.id().equals(original.id()))
                .filter(
                        e ->
                                !args.has("equipmentId")
                                        || e.equipmentIds().contains(id(args, "equipmentId")))
                .filter(
                        e ->
                                e.movementCategoryId() != null
                                                && e.movementCategoryId()
                                                        .equals(original.movementCategoryId())
                                        || e.muscles().stream()
                                                .anyMatch(
                                                        m ->
                                                                m.role().equals("primary")
                                                                        && original.muscles()
                                                                                .contains(m)))
                .limit(SEARCH_LIMIT)
                .map(
                        e ->
                                Map.of(
                                        "exerciseId",
                                        e.id(),
                                        "name",
                                        e.name(),
                                        "resultType",
                                        e.resultType()))
                .toList();
    }

    private Object profile(UUID user) {
        var profile = reads.profile(user, null).profile();
        if (profile == null) return Map.of();
        ObjectNode data = json.valueToTree(profile.payload());
        data.put("revision", profile.revision());
        data.retain(
                Set.of(
                        "revision",
                        "weightGrams",
                        "heightMm",
                        "trainingStartedOn",
                        "sportDirections",
                        "goals",
                        "goalDeadline",
                        "equipmentNotes",
                        "exercisePreferences",
                        "schedule"));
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
                .filter(e -> e.name().toLowerCase(Locale.ROOT).contains(query))
                .limit(SEARCH_LIMIT)
                .map(
                        e ->
                                Map.of(
                                        "exerciseId",
                                        e.id(),
                                        "name",
                                        e.name(),
                                        "resultType",
                                        e.resultType()))
                .toList();
    }

    private Object progress(UUID user, UUID exercise, int offset) {
        if (offset > WebReadService.MAX_HISTORY_OFFSET) throw new IllegalArgumentException();
        return reads
                .history(user, null, exercise, WebReadService.MAX_HISTORY_LIMIT, offset)
                .entries()
                .stream()
                .map(entry -> Map.of("session", entry, "volumeKg", volume(entry)))
                .toList();
    }

    private BigDecimal volume(HistoryEntry entry) {
        return entry.sets().stream()
                .filter(s -> !"warmup".equals(s.setType()))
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
