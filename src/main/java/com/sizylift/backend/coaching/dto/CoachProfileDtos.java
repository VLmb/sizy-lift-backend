package com.sizylift.backend.coaching.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Профиль тренера (docs/coaching.md, «Профиль тренера»). */
public final class CoachProfileDtos {

    public static final int ABOUT_MAX = 600;
    public static final int PHOTOS_MAX = 6;

    private CoachProfileDtos() {
    }

    /** Любое поле может быть {@code null}: показываются только заполненные. */
    public record Contacts(String telegram, String phone, String email) {
    }

    /** {@code photoIds} — по порядку показа, первое фото главное. */
    public record CoachProfileResponse(String about, Contacts contacts, List<UUID> photoIds) {
    }

    /** Профиль целиком: чего нет в запросе, то убирается. */
    public record CoachProfileRequest(@Size(max = ABOUT_MAX) String about, Contacts contacts,
                                      @NotNull @Size(max = PHOTOS_MAX) List<@NotNull UUID> photoIds) {
    }

    /** Что видит приглашённый до вступления: без контактов. */
    public record InviteProfileResponse(String about, List<UUID> photoIds) {
    }

    public record PhotoResponse(UUID id) {
    }
}
