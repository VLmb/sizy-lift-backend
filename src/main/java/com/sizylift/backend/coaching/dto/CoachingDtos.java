package com.sizylift.backend.coaching.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import java.time.LocalDate;

import com.sizylift.backend.coaching.dto.CoachProfileDtos.CoachProfileResponse;
import com.sizylift.backend.coaching.dto.CoachProfileDtos.InviteProfileResponse;
import com.sizylift.backend.coaching.service.CoachProgramCopies;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Контракт /api/v2/coaching (docs/coaching.md). */
public final class CoachingDtos {

    private CoachingDtos() {
    }

    public record EnabledRequest(@NotNull Boolean enabled) {
    }

    /**
     * {@code coach} — связь, где вызывающий подопечный; {@code athletes} — где он тренер. Только активные.
     * {@code profile} — свой профиль тренера; {@code null}, пока не заполнен.
     */
    public record OverviewResponse(boolean coachEnabled, LinkResponse coach, List<LinkResponse> athletes,
                                   CoachProfileResponse profile) {
    }

    /**
     * {@code counterpartName} — имя второй стороны из её профиля, если профиль опубликован.
     * {@code counterpartProfile} — профиль тренера, его видит подопечный; у связи с подопечным и у
     * незаполненного профиля — {@code null}.
     */
    public record LinkResponse(UUID id, UUID coachId, UUID athleteId, boolean healthAccess, Instant createdAt,
                               Instant endedAt, String counterpartName,
                               CoachProfileResponse counterpartProfile) {
    }

    /** Токен показывается один раз; ссылку {@code https://<домен>/invite/<token>} строит приложение. */
    public record InviteResponse(String token, Instant expiresAt) {
    }

    /** Что подопечный видит до принятия: кто приглашает и какие данные увидит тренер. */
    public record InvitePreviewResponse(UUID coachId, String coachName, Instant expiresAt, List<String> coachSees,
                                        List<String> coachSeesWithHealthAccess,
                                        InviteProfileResponse coachProfile) {
    }

    /**
     * Создание приглашения; {@code programId} — необязательная своя программа тренера (CR-02), {@code name} —
     * необязательное имя приглашения для списка ожидающих (до 200 символов).
     */
    public record CreateInviteRequest(UUID programId, String name) {
    }

    /**
     * Страница приглашения до входа (CR-02): имя тренера, что он увидит, и состав привязанной программы
     * ({@code null}, если её нет), фото и текст тренера о себе. Больше ничего: ни id тренера, ни срока, ни весов,
     * ни контактов.
     */
    public record PublicInviteResponse(String coachName, List<String> coachSees,
                                       List<String> coachSeesWithHealthAccess, CoachProgramCopies.Preview program,
                                       InviteProfileResponse coachProfile) {
    }

    public static final int NOTES_MAX = 4000;
    public static final int START_NAME_MAX = 200;
    public static final int TARGETS_MAX = 20;
    public static final int GOALS_MAX = 10;
    public static final int GOAL_TEXT_MAX = 200;

    /**
     * Карточка подопечного у тренера (CR-18): заметки, старт и целевые упражнения. {@code targetExerciseIds}
     * {@code null} — тренер не выбирал (клиент берёт присед, жим лёжа и становую); пустой список — выбрал «ничего».
     * Цели (веб, minimal-2026-11): {@code goals} — своими словами, {@code exerciseGoals} — целевой вес упражнения;
     * {@code null} — не менять (старые клиенты их не присылают), пустой список — убрать все.
     */
    public record CardRequest(@Size(max = NOTES_MAX) String notes, LocalDate startDate,
                              @Size(max = START_NAME_MAX) String startName,
                              @Size(max = TARGETS_MAX) List<@NotNull UUID> targetExerciseIds,
                              @Size(max = GOALS_MAX) List<@NotBlank @Size(max = GOAL_TEXT_MAX) String> goals,
                              @Size(max = TARGETS_MAX) List<@NotNull @Valid ExerciseGoal> exerciseGoals) {
    }

    /** Целевой вес упражнения в граммах. */
    public record ExerciseGoal(@NotNull UUID exerciseId, @NotNull @Positive Integer weightGrams) {
    }

    public record CardResponse(String notes, LocalDate startDate, String startName, List<UUID> targetExerciseIds,
                               List<String> goals, List<ExerciseGoal> exerciseGoals, Instant updatedAt) {
    }
}
