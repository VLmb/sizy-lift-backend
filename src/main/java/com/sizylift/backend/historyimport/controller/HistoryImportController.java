package com.sizylift.backend.historyimport.controller;

import com.sizylift.backend.historyimport.dto.HistoryImportDtos;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.ColumnsRequest;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.ColumnsResponse;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.Failure;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.TextRequest;
import com.sizylift.backend.historyimport.dto.HistoryImportDtos.TextResponse;
import com.sizylift.backend.historyimport.service.HistoryImportFailure;
import com.sizylift.backend.historyimport.service.HistoryImportService;
import com.sizylift.backend.identity.controller.AuthenticatedAccount;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Импорт истории тренировок из других приложений: docs/history-import.md. */
@RestController
@RequestMapping("/api/v2/history-imports")
public class HistoryImportController {
    private final AuthenticatedAccount accounts;
    private final HistoryImportService imports;

    public HistoryImportController(AuthenticatedAccount accounts, HistoryImportService imports) {
        this.accounts = accounts;
        this.imports = imports;
    }

    @PostMapping(path = "/columns", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ColumnsResponse columns(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ColumnsRequest request) {
        return imports.columns(accounts.resolve(jwt).id(), request);
    }

    @PostMapping(path = "/text", consumes = MediaType.APPLICATION_JSON_VALUE)
    public TextResponse text(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TextRequest request) {
        return imports.text(accounts.resolve(jwt).id(), request);
    }

    @PostMapping(path = "/matches", consumes = MediaType.APPLICATION_JSON_VALUE)
    public HistoryImportDtos.Matches matches(@AuthenticationPrincipal Jwt jwt,
                                             @Valid @RequestBody HistoryImportDtos.MatchRequest request) {
        return imports.matches(accounts.resolve(jwt).id(), request);
    }

    @ExceptionHandler(HistoryImportFailure.class)
    ResponseEntity<Failure> failure(HistoryImportFailure failure) {
        return ResponseEntity.status(failure.status()).body(new Failure(failure.code(), failure.getMessage()));
    }
}
