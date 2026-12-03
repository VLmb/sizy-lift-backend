package com.sizylift.backend.standards.controller;

import java.time.Duration;

import com.sizylift.backend.standards.dto.PowerliftingStandards;
import com.sizylift.backend.standards.service.PowerliftingStandardsService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Публичный справочник нормативов: без входа, для страницы сайта и приложения (docs/standards.md). */
@RestController
public class PowerliftingStandardsController {
    public static final String PATH = "/api/v1/standards/powerlifting";
    private static final Duration MAX_AGE = Duration.ofHours(1);

    private final PowerliftingStandardsService service;

    public PowerliftingStandardsController(PowerliftingStandardsService service) {
        this.service = service;
    }

    @GetMapping(PATH)
    public ResponseEntity<PowerliftingStandards> standards(
            @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch) {
        var etag = service.etag();
        var cache = CacheControl.maxAge(MAX_AGE).cachePublic();
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).cacheControl(cache).build();
        }
        return ResponseEntity.ok().eTag(etag).cacheControl(cache).body(service.standards());
    }
}
