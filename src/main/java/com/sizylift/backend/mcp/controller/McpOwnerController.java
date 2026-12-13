package com.sizylift.backend.mcp.controller;

import com.sizylift.backend.identity.controller.AuthenticatedAccount;
import com.sizylift.backend.mcp.repository.ActionRepository.Access;
import com.sizylift.backend.mcp.service.McpActions;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v2/mcp")
public class McpOwnerController {
    private final AuthenticatedAccount accounts;
    private final McpActions actions;

    McpOwnerController(AuthenticatedAccount accounts, McpActions actions) {
        this.accounts = accounts;
        this.actions = actions;
    }

    @GetMapping
    public Object dashboard(@AuthenticationPrincipal Jwt jwt) {
        return actions.dashboard(accounts.resolve(jwt).id());
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void settings(@AuthenticationPrincipal Jwt jwt, @RequestBody Access access) {
        actions.configure(accounts.resolve(jwt).id(), access);
    }

    @PostMapping("/{key}/approve")
    public Object approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID key) {
        return actions.apply(accounts.resolve(jwt).id(), key, true);
    }

    @PostMapping("/{key}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID key) {
        actions.cancel(accounts.resolve(jwt).id(), key);
    }

    @PostMapping("/{key}/undo")
    public Object undo(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID key) {
        return actions.undo(accounts.resolve(jwt).id(), key);
    }

    @PostMapping("/memory/{kind}/{target}/{revision}/forget")
    public Object forget(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String kind,
            @PathVariable UUID target,
            @PathVariable long revision) {
        return actions.forget(accounts.resolve(jwt).id(), kind, target, revision);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public void stale() {}
}
