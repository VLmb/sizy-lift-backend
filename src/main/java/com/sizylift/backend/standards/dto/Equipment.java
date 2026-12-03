package com.sizylift.backend.standards.dto;

import com.fasterxml.jackson.annotation.JsonValue;

/** {@code WRAPS} — без экипировки, но в коленных бинтах («классика» WRPF). */
public enum Equipment {
    RAW("raw"), WRAPS("wraps"), SINGLE_PLY("single-ply"), MULTI_PLY("multi-ply");

    private final String code;

    Equipment(String code) { this.code = code; }

    @JsonValue
    public String code() { return code; }
}
