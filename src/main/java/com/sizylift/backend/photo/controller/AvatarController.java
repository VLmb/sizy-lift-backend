package com.sizylift.backend.photo.controller;

import java.util.UUID;

import com.sizylift.backend.identity.controller.AuthenticatedAccount;
import com.sizylift.backend.photo.dto.AvatarVersion;
import com.sizylift.backend.photo.service.AvatarService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(AvatarController.PATH)
public class AvatarController {
    public static final String PATH = "/api/v2/avatar";
    private final AuthenticatedAccount accounts;
    private final AvatarService avatars;

    public AvatarController(AuthenticatedAccount accounts, AvatarService avatars) {
        this.accounts = accounts;
        this.avatars = avatars;
    }

    @GetMapping
    public ResponseEntity<AvatarVersion> state(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(avatars.state(accounts.resolve(jwt).id()));
    }

    @GetMapping(path = "/{version}", produces = MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID version) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(avatars.read(accounts.resolve(jwt).id(), version));
    }

    @PutMapping(consumes = MediaType.IMAGE_JPEG_VALUE)
    public AvatarVersion upload(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID base,
                                @RequestBody byte[] jpeg) {
        return avatars.replace(accounts.resolve(jwt).id(), base, jpeg);
    }

    @DeleteMapping
    public AvatarVersion delete(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID base) {
        return avatars.replace(accounts.resolve(jwt).id(), base, null);
    }
}
