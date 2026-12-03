package com.sizylift.backend.standards.dto;

import com.fasterxml.jackson.annotation.JsonValue;

/** Дивизион по допинг-контролю. У ФПР все старты — с контролем. */
public enum Doping {
    TESTED("tested"), UNTESTED("untested");

    private final String code;

    Doping(String code) { this.code = code; }

    @JsonValue
    public String code() { return code; }
}
