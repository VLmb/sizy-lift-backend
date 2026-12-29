package com.sizylift.backend.publication.service;

import java.util.Set;

/** Коды типов агрегатов (docs/publication.md, «Агрегаты»; docs/coaching.md). */
public final class AggregateType {

    public static final String WORKOUT = "workout";
    public static final String PROGRAM = "program";
    public static final String PROGRAM_DECISION = "program_decision";
    public static final String EXERCISE = "exercise";
    public static final String ATHLETE_PROFILE = "athlete_profile";
    public static final String ONE_REP_MAX = "one_rep_max";
    public static final String INJURY = "injury";
    public static final String CONTRAINDICATION = "contraindication";
    /** Перенос тренировки подопечным; только sync v2 (docs/coaching.md). */
    public static final String WORKOUT_RESCHEDULE = "workout_reschedule";
    /** Комментарий к тренировке; только sync v2. */
    public static final String WORKOUT_COMMENT = "workout_comment";
    /** Разовая тренировка без программы; только sync v2 (ADR-0011). */
    public static final String STANDALONE_WORKOUT = "standalone_workout";
    /** Медаль за разрядный норматив; только sync v2, только владельцу (docs/sync.md, «Медали»). */
    public static final String ACHIEVEMENT = "achievement";
    /** Запись журнала веса тела; только sync v2, в ленту — только владельцу (docs/sync.md, «Вес тела»). */
    public static final String BODY_WEIGHT = "body_weight";

    /** Типы публикации v1: старое приложение других не шлёт, а правила новых типов есть только в sync v2. */
    public static final Set<String> V1 = Set.of(WORKOUT, PROGRAM, EXERCISE, ATHLETE_PROFILE, ONE_REP_MAX, INJURY,
            CONTRAINDICATION);

    private AggregateType() {
    }
}
