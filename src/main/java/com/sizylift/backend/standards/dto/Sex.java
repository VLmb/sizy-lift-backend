package com.sizylift.backend.standards.dto;

import com.fasterxml.jackson.annotation.JsonValue;

public enum Sex {
    MALE("male"), FEMALE("female");

    private final String code;

    Sex(String code) { this.code = code; }

    @JsonValue
    public String code() { return code; }
}
