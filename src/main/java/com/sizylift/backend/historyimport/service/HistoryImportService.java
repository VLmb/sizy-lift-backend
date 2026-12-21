package com.sizylift.backend.historyimport.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.sizylift.backend.historyimport.config.HistoryImportProperties;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.ColumnsRequest;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.ColumnsResponse;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.TextRequest;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.TextResponse;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.TextSet;
import com.sizylift.backend.historyimport.model.HistoryImportModel;
import com.sizylift.backend.historyimport.repository.HistoryImportRepository;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Импорт истории тренировок (docs/history-import.md). Известные форматы приложение разбирает само; сюда приходит
 * только то, что без модели не понять: шапка и первые строки незнакомой таблицы (ответ — карта колонок, сами
 * тренировки остаются на устройстве) или записи свободным текстом (ответ — подходы). Ответу модели не верим на
 * слово: карта сверяется с шапкой, строки шаблона — с ограничениями подходов. Ничего не сохраняется.
 */
@Service
public class HistoryImportService {
    private static final Set<String> LAYOUTS = Set.of("sets", "exercises");
    private static final Set<String> UNITS = Set.of("kg", "lb");
    private static final Set<String> DATE_ORDERS = Set.of("ymd", "dmy", "mdy");
    private static final int TEXT_FIELDS = 8;
    private static final int MAX_EXERCISE_CHARS = 100;
    private static final int MAX_NOTE_CHARS = 200;
    private static final int MAX_SETS = 30;
    private static final int MAX_REPS = 1000;
    private static final int MAX_SECONDS = 86_400;
    private static final BigDecimal MAX_WEIGHT = BigDecimal.valueOf(1000);
    private static final BigDecimal MIN_RPE = BigDecimal.ONE;
    private static final BigDecimal MAX_RPE = BigDecimal.TEN;
    private static final LocalDate EARLIEST = LocalDate.of(1950, 1, 1);

    private final HistoryImportModel model;
    private final HistoryImportRepository repository;
    private final HistoryImportProperties properties;
    private final ObjectMapper json;
    private final Clock clock;

    public HistoryImportService(HistoryImportModel model, HistoryImportRepository repository,
                                HistoryImportProperties properties, ObjectMapper json, Clock clock) {
        this.model = model;
        this.repository = repository;
        this.properties = properties;
        this.json = json;
        this.clock = clock;
    }

    public ColumnsResponse columns(UUID user, ColumnsRequest request) {
        var header = request.header();
        if (header.size() > properties.maxColumns())
            throw HistoryImportFailure.invalid("Слишком много колонок.");
        if (request.rows().size() > properties.maxRows())
            throw HistoryImportFailure.invalid("Слишком много строк для примера.");
        var rows = new ArrayList<List<String>>();
        for (var row : request.rows()) {
            if (row == null || row.size() > properties.maxColumns())
                throw HistoryImportFailure.invalid("Строка шире шапки.");
            rows.add(row.stream().map(cell -> cell == null ? "" : cell).toList());
        }
        var cells = new ArrayList<String>(header);
        rows.forEach(cells::addAll);
        if (cells.stream().anyMatch(cell -> cell != null && cell.length() > properties.maxCellChars()))
            throw HistoryImportFailure.invalid("Слишком длинное значение в ячейке.");
        var message = json.writeValueAsString(Map.of("header", header.stream()
                .map(cell -> cell == null ? "" : cell).toList(), "rows", rows));
        var reply = call(HistoryImportPrompts.COLUMNS, message, user);
        return columns(reply.text(), header.size());
    }

    public TextResponse text(UUID user, TextRequest request) {
        var text = request.text().strip();
        if (text.isEmpty()) throw HistoryImportFailure.invalid("Нет текста.");
        if (text.length() > properties.maxTextChars())
            throw HistoryImportFailure.invalid("Текст длиннее " + properties.maxTextChars() + " символов.");
        var today = request.today();
        var serverToday = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        // Дата устройства может отличаться на часовой пояс, но не на дни.
        if (today.isBefore(serverToday.minusDays(2)) || today.isAfter(serverToday.plusDays(2)))
            throw HistoryImportFailure.invalid("Неверная дата устройства.");
        var reply = call(HistoryImportPrompts.text(today), text, user);
        return text(reply.text(), reply.truncated(), today);
    }

    private static final int MAX_CANDIDATES = 3;
    private static final Set<String> STATUSES = Set.of("equivalent", "ambiguous", "variation", "unknown");

    public HistoryImportDtos.Matches matches(UUID user, HistoryImportDtos.MatchRequest request) {
        var catalog = repository.catalog();
        var names = catalog.stream().map(e -> new HistoryImportDtos.Source(e.name(), e.resultType())).toList();
        var message = json.writeValueAsString(Map.of("catalog", names, "exercises", request.exercises()));
        var reply = call(HistoryImportPrompts.MATCHES, message, user);
        if (reply.truncated()) throw HistoryImportFailure.model();
        try {
            var rows = json.readTree(unfence(reply.text())).path("matches");
            int size = request.exercises().size();
            if (!rows.isArray() || rows.size() != size) throw HistoryImportFailure.model();
            var seen = new java.util.HashSet<Integer>();
            var matches = new ArrayList<HistoryImportDtos.Match>();
            for (var row : rows) {
                int source = index(row.path("source"), size);
                if (!seen.add(source)) throw HistoryImportFailure.model();
                matches.add(match(row, source, catalog));
            }
            return new HistoryImportDtos.Matches(matches);
        } catch (JacksonException e) {
            throw HistoryImportFailure.model();
        }
    }

    private static HistoryImportDtos.Match match(JsonNode row, int source,
                                                  List<HistoryImportRepository.Exercise> catalog) {
        var status = row.path("status").asString("");
        var candidates = row.path("candidates");
        if (!STATUSES.contains(status) || !candidates.isArray() || candidates.size() > MAX_CANDIDATES
                || ("equivalent".equals(status) && candidates.size() != 1)
                || ("unknown".equals(status) && !candidates.isEmpty())) throw HistoryImportFailure.model();
        var ids = new ArrayList<String>();
        for (var candidate : candidates) {
            var id = catalog.get(index(candidate, catalog.size())).id();
            if (ids.contains(id)) throw HistoryImportFailure.model();
            ids.add(id);
        }
        return new HistoryImportDtos.Match(source, status, ids);
    }

    private static int index(JsonNode value, int size) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0 || value.asInt() >= size)
            throw HistoryImportFailure.model();
        return value.asInt();
    }

    private HistoryImportModel.Reply call(String instructions, String message, UUID user) {
        if (!model.available()) throw HistoryImportFailure.disabled();
        if (!repository.consume(user, LocalDate.now(clock.withZone(ZoneOffset.UTC)), properties.dailyLimit()))
            throw HistoryImportFailure.limit();
        try {
            return model.complete(instructions, message);
        } catch (HistoryImportModel.Unavailable e) {
            throw HistoryImportFailure.model();
        }
    }

    /** Карта колонок из ответа модели: номера в пределах шапки, без повторов, дата и упражнение обязательны. */
    ColumnsResponse columns(String reply, int width) {
        JsonNode node;
        try {
            node = json.readTree(unfence(reply));
        } catch (JacksonException e) {
            throw HistoryImportFailure.model();
        }
        if (!node.isObject()) throw HistoryImportFailure.model();
        if (node.has("error")) throw HistoryImportFailure.columnsNotFound();
        var used = new ArrayList<Integer>();
        var date = column(node, "date", width, used);
        var exercise = column(node, "exercise", width, used);
        if (date == null || exercise == null) throw HistoryImportFailure.columnsNotFound();
        var layout = choice(node, "layout", LAYOUTS, "sets");
        var weight = column(node, "weight", width, used);
        var reps = column(node, "reps", width, used);
        // Число подходов в строке имеет смысл только у строки на упражнение; иначе не читаем.
        var sets = "exercises".equals(layout) ? column(node, "sets", width, used) : null;
        var duration = column(node, "duration", width, used);
        var distance = column(node, "distance", width, used);
        if (weight == null && reps == null && duration == null && distance == null)
            throw HistoryImportFailure.columnsNotFound();
        var warmups = new ArrayList<String>();
        node.path("warmupValues").forEach(value -> {
            if (value.isString() && !value.asString().isBlank() && warmups.size() < 10)
                warmups.add(value.asString().strip());
        });
        return new ColumnsResponse(layout, date, column(node, "workout", width, used), exercise,
                column(node, "setOrder", width, used), weight, reps, sets,
                column(node, "rpe", width, used), column(node, "note", width, used), duration, distance,
                column(node, "setType", width, used), List.copyOf(warmups),
                choice(node, "weightUnit", UNITS, "kg"), choice(node, "dateOrder", DATE_ORDERS, "ymd"));
    }

    /** Строки шаблона «дата | упражнение | вес | повторы | подходов | секунды | RPE | заметка». */
    TextResponse text(String reply, boolean truncated, LocalDate today) {
        var sets = new ArrayList<TextSet>();
        int skipped = 0;
        var lines = unfence(reply).lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        if (lines.size() == 1 && lines.getFirst().equalsIgnoreCase("NONE"))
            return new TextResponse(List.of(), 0, truncated);
        for (int i = 0; i < lines.size(); i++) {
            // Последняя строка обрезанного ответа может быть недописана.
            if (truncated && i == lines.size() - 1) break;
            var set = line(lines.get(i), today);
            if (set == null) skipped++;
            else sets.add(set);
        }
        return new TextResponse(List.copyOf(sets), skipped, truncated);
    }

    private static TextSet line(String line, LocalDate today) {
        var parts = line.split("\\|", -1);
        if (parts.length != TEXT_FIELDS) return null;
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].strip();
        try {
            LocalDate date = null;
            if (!empty(parts[0])) {
                date = LocalDate.parse(parts[0]);
                if (date.isBefore(EARLIEST) || date.isAfter(today.plusDays(1))) return null;
            }
            var exercise = parts[1];
            if (empty(exercise) || exercise.length() > MAX_EXERCISE_CHARS) return null;
            var weight = decimal(parts[2]);
            if (weight != null && (weight.signum() < 0 || weight.compareTo(MAX_WEIGHT) > 0)) return null;
            var reps = integer(parts[3]);
            if (reps != null && (reps < 1 || reps > MAX_REPS)) return null;
            var count = integer(parts[4]);
            int sets = count == null ? 1 : count;
            if (sets < 1 || sets > MAX_SETS) return null;
            var seconds = integer(parts[5]);
            if (seconds != null && (seconds < 1 || seconds > MAX_SECONDS)) return null;
            if (reps == null && seconds == null) return null;
            var rpe = decimal(parts[6]);
            if (rpe != null && (rpe.compareTo(MIN_RPE) < 0 || rpe.compareTo(MAX_RPE) > 0)) return null;
            var note = empty(parts[7]) ? null : parts[7];
            if (note != null && note.length() > MAX_NOTE_CHARS) note = note.substring(0, MAX_NOTE_CHARS);
            return new TextSet(date, exercise, weight, reps, sets, seconds, rpe, note);
        } catch (DateTimeParseException | NumberFormatException e) {
            return null;
        }
    }

    private static Integer column(JsonNode node, String field, int width, List<Integer> used) {
        var value = node.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber()) throw HistoryImportFailure.model();
        int index = value.asInt();
        if (index < 0 || index >= width) throw HistoryImportFailure.model();
        // Одна колонка — одно поле: повтор означает, что модель гадала.
        if (used.contains(index)) throw HistoryImportFailure.model();
        used.add(index);
        return index;
    }

    private static String choice(JsonNode node, String field, Set<String> allowed, String fallback) {
        var value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return fallback;
        var text = value.asString("");
        if (!allowed.contains(text)) throw HistoryImportFailure.model();
        return text;
    }

    private static boolean empty(String value) {
        return value.isEmpty() || value.equals("-") || value.equals("—");
    }

    private static Integer integer(String value) {
        return empty(value) ? null : Integer.valueOf(value);
    }

    private static BigDecimal decimal(String value) {
        return empty(value) ? null : new BigDecimal(value.replace(',', '.'));
    }

    /** Ответ в ```json …``` — снимаем обёртку. */
    private static String unfence(String text) {
        var value = text.strip();
        if (value.startsWith("```")) {
            int start = value.indexOf('\n');
            int end = value.lastIndexOf("```");
            if (start > 0 && end > start) return value.substring(start + 1, end).strip();
        }
        return value;
    }
}
