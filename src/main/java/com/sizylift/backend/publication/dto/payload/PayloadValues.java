package com.sizylift.backend.publication.dto.payload;

/** Допустимые значения и пределы payload v1; перечисления совпадают с CHECK-ограничениями SQLite в приложении. */
final class PayloadValues {

    static final String RESULT_TYPE = "weight_reps|added_weight_reps|reps|duration|distance_time|free";
    static final String SET_TYPE = "warmup|working|top|backoff|drop";
    static final String BLOCK_TYPE = "single|group|circuit|interval|free";
    static final String GROUP_LABEL = "superset|triset|giant_set";
    static final String FREE_KIND = "warmup|cooldown|mobility";
    static final String SEX = "female|male|other|unspecified";
    static final String MUSCLE_ROLE = "primary|secondary";
    static final String INJURY_STATUS = "active|past";
    static final String PROGRAM_STATUS = "draft|active";
    static final String WORKOUT_QUALITY = "bad|okay|great";
    static final String SET_COMPLETION = "pending|completed|skipped";
    static final String RECORD_TYPE = "maximum_weight|estimated_one_rep_max";
    /** Медали (docs/sync.md, «Медали»): коды федераций из справочника нормативов. */
    static final String FEDERATION = "[a-z]{2,16}";
    static final String DISCIPLINE = "powerlifting|squat|bench|deadlift";
    static final String ACHIEVEMENT_SOURCE = "fact|e1rm";
    static final String ACHIEVEMENT_RANK = "3|2|1|kms|ms|msmk|elite|pro";
    static final String ACHIEVEMENT_ORIGIN = "auto|manual";
    static final String STANDARDS_SEX = "male|female";
    static final String EQUIPMENT = "raw|wraps|single-ply|multi-ply";
    static final String DOPING = "tested|untested";

    static final int SHORT_TEXT = 200;
    static final int LONG_TEXT = 4000;
    /** План нагрузки строки (JSON клиента, docs/load-plan.md). */
    static final int LOAD_PLAN = 8000;
    /** Последний номер упражнения на одном месте дня (docs/exercise-slots.md). */
    static final int MAX_SLOT_VARIANT = 99;

    /** RPE хранится в десятых долях: 5.0–10.0. */
    static final int RPE_TENTHS_MIN = 50;
    static final int RPE_TENTHS_MAX = 100;

    /** Процент от ПМ в плановом подходе хранится в десятых долях: 0,1–150 %. */
    static final int PERCENT_ONE_RM_TENTHS_MIN = 1;
    static final int PERCENT_ONE_RM_TENTHS_MAX = 1500;

    static final int MAX_SPORT_DIRECTIONS = 20;
    static final int MAX_MUSCLES = 30;
    /** До двух основных групп мышц у упражнения (PWA-08). */
    static final int MAX_PRIMARY_MUSCLES = 2;
    /** До трёх побочных групп мышц: с каталога 2026.11.5 групп стало больше. */
    static final int MAX_SECONDARY_MUSCLES = 3;
    static final String PRIMARY_ROLE = "primary";
    static final int MAX_EQUIPMENT = 30;
    static final int MAX_CYCLES = 50;
    /** Два года по неделе. */
    static final int MAX_WEEKS_PER_CYCLE = 104;
    /** До двух тренировок в день. */
    static final int MAX_WORKOUTS_PER_WEEK = 14;
    static final int MAX_BLOCKS = 100;
    static final int MAX_EXERCISES_PER_BLOCK = 50;
    static final int MAX_SETS_PER_EXERCISE = 200;
    /** Ступени дропсета под одним подходом. */
    static final int MAX_DROPS_PER_SET = 20;
    static final int MAX_PLAN_SNAPSHOTS = 2000;
    static final int MAX_RECORD_EVENTS = 2000;

    private PayloadValues() {
    }
}
