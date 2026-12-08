package com.sizylift.backend.imports.dto;

import java.util.List;

import static com.sizylift.backend.imports.dto.ImportLimits.DAYS_PER_WEEK;

/**
 * Черновик импорта в API и хранении; сервер строит его из строк шаблона модели (docs/imports.md, «Шаблон»).
 * Пустая строка числового поля означает неизвестное значение, а не ноль.
 * {@code plan} — каркас программы: все недели с днями и состоянием разбора, пока недели заполняются и после;
 * {@code warnings} — что сервер пропустил или поправил при разборе ответа модели;
 * {@code rules} — правила чтения источника из каркаса («Правило:»), которым следуют все части разбора;
 * {@code schedule} — график из строки «График:» каркаса (шаблон и «старт=»), по которому сервер ставит дни.
 */
public record ImportDraftV1(int schemaVersion, boolean needsClarification, String clarificationMessage,
                            Draft programDraft, List<Resolution> exerciseResolutions, List<PlannedWeek> plan,
                            List<String> warnings, List<String> rules, String schedule) {
    public static final String PENDING = "pending";
    public static final String ACTIVE = "active";
    public static final String DONE = "done";
    public static final String FAILED = "failed";

    public ImportDraftV1 {
        plan = plan == null ? List.of() : List.copyOf(plan);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        rules = rules == null ? List.of() : List.copyOf(rules);
        schedule = schedule == null ? "" : schedule;
    }

    public ImportDraftV1(int schemaVersion, boolean needsClarification, String clarificationMessage,
                         Draft programDraft, List<Resolution> exerciseResolutions) {
        this(schemaVersion, needsClarification, clarificationMessage, programDraft, exerciseResolutions, List.of(), List.of(), List.of(), "");
    }

    /**
     * Неделя каркаса. {@code status}: pending — ещё не разобрана, active — разбирается сейчас, done — готова,
     * failed — разобрать не удалось (её можно разобрать заново). {@code copyOf} — номер недели, которую она повторяет.
     */
    public record PlannedWeek(int number, String cycle, String name, List<String> days, Integer copyOf, String status) { }

    public boolean hasFailedWeeks() { return plan.stream().anyMatch(week -> FAILED.equals(week.status())); }

    public record Draft(String name, String description, List<Cycle> cycles) { }
    public record Cycle(String key, String name, List<Week> weeks) { }
    /**
     * {@code startOffset} и {@code endOffset} — первый и последний день недели от даты старта программы (неделя
     * чередования или с датами бывает не 7 дней); null в черновиках до графиков — неделя N занимает 7·(N−1)…7·N−1.
     */
    public record Week(String key, int number, String name, List<Day> workouts, Integer startOffset, Integer endOffset) {
        public Week(String key, int number, String name, List<Day> workouts) { this(key, number, name, workouts, null, null); }

        public int start() { return startOffset != null ? startOffset : (number - 1) * DAYS_PER_WEEK; }

        public int end() { return endOffset != null ? endOffset : start() + DAYS_PER_WEEK - 1; }
    }
    /**
     * dayOffset отсчитывается от даты старта всей программы. {@code label} — день как в источнике («Пн», «2», «A»,
     * «07.12.2026»): по нему сервер снова ставит день, если неделя дописывается после перезапуска.
     */
    public record Day(String key, String title, int dayOffset, List<Block> blocks, String label) {
        public Day {
            label = label == null ? "" : label;
        }

        public Day(String key, String title, int dayOffset, List<Block> blocks) { this(key, title, dayOffset, blocks, ""); }
    }
    public record Block(String key, String blockType, String groupLabel, String title, String description,
                        List<Exercise> exercises) { }
    public record Exercise(String key, String resolutionKey, String comment, List<String> sourceRefs,
                           List<Prescription> sets) { }
    public record Prescription(String key, String count, String repetitions, String weightKg,
                                String percentOneRm, String durationSeconds, String distanceMeters,
                                String rpe, String rir, String restSeconds, String setType, String note,
                                List<String> sourceRefs) { }
    public record Resolution(String key, String originalName, String status, String exerciseId,
                              List<String> candidates, String proposedName, String proposedResultType,
                              List<String> sourceRefs) { }
}
