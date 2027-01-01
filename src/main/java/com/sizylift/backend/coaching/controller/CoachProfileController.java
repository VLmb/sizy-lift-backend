package com.sizylift.backend.coaching.controller;

import java.util.List;
import java.util.UUID;

import com.sizylift.backend.coaching.dto.CoachProfileDtos.CoachProfileRequest;
import com.sizylift.backend.coaching.dto.CoachProfileDtos.CoachProfileResponse;
import com.sizylift.backend.coaching.dto.CoachProfileDtos.Contacts;
import com.sizylift.backend.coaching.dto.CoachProfileDtos.PhotoResponse;
import com.sizylift.backend.coaching.service.CoachProfileService;
import com.sizylift.backend.identity.controller.AuthenticatedAccount;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Профиль тренера и его фото (docs/coaching.md, «Профиль тренера»). */
@RestController
@RequestMapping("/api/v2/coaching")
public class CoachProfileController {

    private static final CoachProfileResponse EMPTY =
            new CoachProfileResponse(null, new Contacts(null, null, null), List.of());

    private final AuthenticatedAccount accounts;
    private final CoachProfileService profiles;

    public CoachProfileController(AuthenticatedAccount accounts, CoachProfileService profiles) {
        this.accounts = accounts;
        this.profiles = profiles;
    }

    @GetMapping("/profile")
    public CoachProfileResponse own(@AuthenticationPrincipal Jwt jwt) {
        return profiles.find(userId(jwt)).orElse(EMPTY);
    }

    @PutMapping("/profile")
    public CoachProfileResponse save(@AuthenticationPrincipal Jwt jwt,
                                     @Valid @RequestBody CoachProfileRequest request) {
        return profiles.save(userId(jwt), request).orElse(EMPTY);
    }

    @PostMapping(path = "/profile/photos", consumes = MediaType.IMAGE_JPEG_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public PhotoResponse upload(@AuthenticationPrincipal Jwt jwt, @RequestBody byte[] jpeg) {
        return new PhotoResponse(profiles.uploadPhoto(userId(jwt), jpeg));
    }

    @GetMapping(path = "/photos/{photoId}", produces = MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> photo(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID photoId) {
        return jpeg(profiles.photo(userId(jwt), photoId));
    }

    /** Без входа, как и страница приглашения: ссылка одноразовая и живёт 7 дней. */
    @GetMapping(path = "/invites/{token}/photos/{photoId}", produces = MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> invitePhoto(@PathVariable String token, @PathVariable UUID photoId) {
        return jpeg(profiles.invitePhoto(token, photoId));
    }

    private static ResponseEntity<byte[]> jpeg(byte[] bytes) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(bytes);
    }

    private UUID userId(Jwt jwt) {
        return accounts.resolve(jwt).id();
    }
}
