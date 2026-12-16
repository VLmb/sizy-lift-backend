package com.sizylift.backend.publication.dto.payload;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import static com.sizylift.backend.publication.dto.payload.PayloadValues.SHORT_TEXT;

/**
 * Взвешивание журнала веса тела (docs/sync.md, «Вес тела»): одна запись на день, вес в граммах. Приложение
 * принимает 30–250 кг; здесь шире, чтобы сервер не спорил с будущим клиентом из-за границ колеса.
 */
public record BodyWeightPayloadV1(
        @NotNull LocalDate measuredOn,
        @NotNull @Min(20_000) @Max(400_000) Integer weightGrams,
        @Size(max = SHORT_TEXT) String note,
        @NotNull Instant createdAt,
        @NotNull Instant updatedAt) implements PayloadV1 {
}
