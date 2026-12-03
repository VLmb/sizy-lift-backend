package com.sizylift.backend.standards.dto;

import com.fasterxml.jackson.annotation.JsonValue;

/** Соревновательная дисциплина: троеборье или одно движение. */
public enum Discipline {
    POWERLIFTING("powerlifting"), SQUAT("squat"), BENCH("bench"), DEADLIFT("deadlift");

    private final String code;

    Discipline(String code) { this.code = code; }

    @JsonValue
    public String code() { return code; }
}
