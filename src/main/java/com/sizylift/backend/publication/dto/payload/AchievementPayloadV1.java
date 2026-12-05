package com.sizylift.backend.publication.dto.payload;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import static com.sizylift.backend.publication.dto.payload.PayloadValues.*;

/**
 * Медаль за разрядный норматив (docs/sync.md, «Медали»). Норматив, категория и вес тела — на момент получения:
 * медаль не меняется, когда вес тела потом меняется. {@code revokedAt} — спортсмен отменил медаль; запись
 * остаётся, чтобы та же тренировка её не вернула.
 */
public record AchievementPayloadV1(
        @NotNull @Pattern(regexp = FEDERATION) String federation,
        @NotNull @Pattern(regexp = DISCIPLINE) String discipline,
        @NotNull @Pattern(regexp = ACHIEVEMENT_SOURCE) String source,
        @NotNull @Pattern(regexp = ACHIEVEMENT_RANK) String rank,
        @NotNull @Pattern(regexp = ACHIEVEMENT_ORIGIN) String origin,
        @NotNull LocalDate achievedOn,
        @Positive Integer valueGrams,
        @NotNull @Positive Integer standardGrams,
        @Positive Integer bodyWeightGrams,
        @NotBlank @Size(max = 16) String weightClass,
        @NotNull @Pattern(regexp = STANDARDS_SEX) String sex,
        @NotNull @Pattern(regexp = EQUIPMENT) String equipment,
        @NotNull @Pattern(regexp = DOPING) String doping,
        UUID workoutId,
        @Size(max = SHORT_TEXT) String place,
        Instant revokedAt,
        @NotNull Instant createdAt,
        @NotNull Instant updatedAt) implements PayloadV1 {

    /** Автоматическую медаль даёт тренировка; ручная может быть без неё. */
    @JsonIgnore
    @AssertTrue(message = "An automatic achievement names its workout.")
    public boolean isWorkoutNamed() {
        return !"auto".equals(origin) || workoutId != null;
    }
}
