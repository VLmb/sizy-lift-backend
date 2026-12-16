package com.sizylift.backend.mcp.service;

import com.sizylift.backend.security.McpSecurity;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Единое описание входных данных для tools/list и проверки tools/call. */
public final class McpTools {
    private static final Field TEXT = new Field("string", null, 0, null, null);
    private static final Field ID = new Field("string", "uuid", 0, null, null);
    private static final Field DATE = new Field("string", "date", 0, null, null);
    private static final Field TIME = new Field("string", "date-time", 0, null, null);
    private static final Field NUMBER = new Field("integer", null, 0, null, null);
    private static final Field SET = object(Map.of("repetitions", NUMBER, "weightGrams", NUMBER));
    private static final Field EXERCISES =
            array(object(Map.of("exerciseId", ID, "sets", array(SET, 40))), 30);
    private static final Field SESSION =
            object(Map.of("title", TEXT, "date", DATE, "exercises", EXERCISES));
    private static final int MAX_SESSIONS = 100;
    private static final int MAX_EDITS = 200;
    private static final String ATHLETE_HINT =
            "Подопечный из coach_athletes; без него — свои данные.";

    private static final List<Tool> TOOLS =
            List.of(
                    read(
                            "training_profile",
                            "Цели, стаж, предпочтения и расписание без медицинских разделов.",
                            Map.of()),
                    read("list_programs", "Программы, статусы и ревизии.", Map.of()),
                    read(
                            "get_program",
                            "План и ID подходов. week — порядковый номер недели по всей программе с"
                                + " 1, 0 — все.",
                            Map.of("programId", ID, "week", NUMBER)),
                    read(
                            "calendar",
                            "План и факт за период до года включительно. Учитывает переносы.",
                            Map.of("from", DATE, "to", DATE)),
                    read(
                            "get_workout",
                            "Выполненная тренировка с подходами и снимками плана.",
                            Map.of("workoutId", ID)),
                    read(
                            "search_exercises",
                            "Поиск по части названия в каталоге и своих упражнениях. Первые 30.",
                            Map.of("query", TEXT)),
                    read(
                            "exercise_progress",
                            "История от новых к старым, по 20 тренировок. Тоннаж без разминки в кг,"
                                + " вес подходов в граммах. offset с 0.",
                            Map.of("exerciseId", ID, "offset", NUMBER)),
                    read(
                            "one_rep_maxes",
                            "Текущие одноповторные максимумы, вес в граммах.",
                            Map.of()),
                    read(
                            "preview_reschedule",
                            "Перенести незавершённую тренировку из календаря. Укажи текущую дату с"
                                + " учётом переносов.",
                            Map.of("plannedId", ID, "from", DATE, "to", DATE)),
                    read(
                            "preview_program",
                            "Подготовить черновик силовой программы. Даты по порядку, недели от"
                                + " первой даты. Веса в граммах, для reps укажи 0. Сначала покажи"
                                + " план пользователю.",
                            Map.of("name", TEXT, "sessions", array(SESSION, MAX_SESSIONS))),
                    read(
                            "preview_workout",
                            "Подготовить запись отдельной выполненной силовой тренировки. Даты"
                                + " начала и конца с часовым поясом. Уточни время и оценку"
                                + " bad/okay/great. Веса в граммах.",
                            Map.of(
                                    "session",
                                    SESSION,
                                    "startedAt",
                                    TIME,
                                    "completedAt",
                                    TIME,
                                    "quality",
                                    TEXT)),
                    read(
                            "preview_set_changes",
                            "Подготовить замену веса в граммах и повторений в простых плановых"
                                + " подходах. Покажи отличия пользователю.",
                            Map.of(
                                    "programId",
                                    ID,
                                    "revision",
                                    NUMBER,
                                    "changes",
                                    array(
                                            object(
                                                    Map.of(
                                                            "setId",
                                                            ID,
                                                            "weightGrams",
                                                            NUMBER,
                                                            "repetitions",
                                                            NUMBER)),
                                            MAX_EDITS))),
                    new Tool(
                            "apply_changes",
                            "Сохранить показанный предпросмотр только после явного подтверждения"
                                + " пользователем. ID действует 10 минут.",
                            object(Map.of("previewId", ID)),
                            true));

    private McpTools() {}

    public static List<?> list(boolean write) {
        var tools = new java.util.ArrayList<Object>(ExtraTools.list(write));
        TOOLS.stream().filter(t -> write || !t.needsWrite()).map(Tool::schema).forEach(tools::add);
        return tools.stream().map(McpTools::withAthlete).toList();
    }

    /** У инструментов режима тренера — необязательный athleteId; у сводки по подопечному — обязательный. */
    @SuppressWarnings("unchecked")
    private static Object withAthlete(Object tool) {
        var schema = (Map<String, Object>) tool;
        var name = (String) schema.get("name");
        if (!McpCoach.ATHLETE_TOOLS.contains(name)) return tool;
        var input = new java.util.LinkedHashMap<>((Map<String, Object>) schema.get("inputSchema"));
        var properties =
                new java.util.LinkedHashMap<>((Map<String, Object>) input.get("properties"));
        properties.put(
                McpCoach.ATHLETE_ID,
                Map.of("type", "string", "format", "uuid", "description", ATHLETE_HINT));
        input.put("properties", properties);
        if (McpCoach.SUMMARY.equals(name)) {
            var required =
                    new java.util.ArrayList<>((java.util.Collection<String>) input.get("required"));
            required.add(McpCoach.ATHLETE_ID);
            input.put("required", required);
        }
        var copy = new java.util.LinkedHashMap<>(schema);
        copy.put("inputSchema", input);
        return copy;
    }

    public static void validate(String name, JsonNode args, boolean write) {
        if (ExtraTools.validate(name, args, write)) return;
        Tool tool =
                TOOLS.stream()
                        .filter(t -> t.name.equals(name) && (write || !t.needsWrite()))
                        .findFirst()
                        .orElseThrow(IllegalArgumentException::new);
        tool.input.validate(args);
    }

    private static Tool read(String name, String description, Map<String, Field> fields) {
        return new Tool(name, description, object(fields), false);
    }

    private static Field object(Map<String, Field> fields) {
        return new Field("object", null, 0, fields, null);
    }

    private static Field array(Field item, int max) {
        return new Field("array", null, max, null, item);
    }

    private record Tool(String name, String description, Field input, boolean mutates) {
        boolean needsWrite() {
            return mutates || name.startsWith("preview_");
        }

        Map<String, Object> schema() {
            var scopes =
                    needsWrite()
                            ? List.of(McpSecurity.READ, McpSecurity.WRITE)
                            : List.of(McpSecurity.READ);
            return Map.of(
                    "name",
                    name,
                    "title",
                    name.replace('_', ' '),
                    "description",
                    description,
                    "inputSchema",
                    input.schema(),
                    "annotations",
                    Map.of(
                            "readOnlyHint",
                            !mutates,
                            "destructiveHint",
                            mutates,
                            "openWorldHint",
                            false),
                    "securitySchemes",
                    List.of(Map.of("type", "oauth2", "scopes", scopes)));
        }
    }

    private record Field(
            String type, String format, int max, Map<String, Field> fields, Field item) {
        Map<String, Object> schema() {
            if (fields != null) {
                var properties = new java.util.TreeMap<String, Object>();
                fields.forEach((key, field) -> properties.put(key, field.schema()));
                return Map.of(
                        "type",
                        type,
                        "properties",
                        properties,
                        "required",
                        properties.keySet(),
                        "additionalProperties",
                        false);
            }
            if (item != null)
                return Map.of("type", type, "items", item.schema(), "minItems", 1, "maxItems", max);
            return format == null ? Map.of("type", type) : Map.of("type", type, "format", format);
        }

        void validate(JsonNode value) {
            if (value == null) throw new IllegalArgumentException();
            if (fields != null && value.isObject() && value.size() == fields.size()) {
                fields.forEach((key, field) -> field.validate(value.get(key)));
            } else if (item != null && value.isArray() && !value.isEmpty() && value.size() <= max) {
                value.forEach(item::validate);
            } else if ("string".equals(type) && value.isString() && !value.asString().isBlank()) {
                if (this == ID) UUID.fromString(value.asString());
                if (this == DATE) LocalDate.parse(value.asString());
                if (this == TIME) Instant.parse(value.asString());
            } else if (!"integer".equals(type)
                    || !value.isIntegralNumber()
                    || !value.canConvertToInt()
                    || value.asInt() < 0) throw new IllegalArgumentException();
        }
    }
}
