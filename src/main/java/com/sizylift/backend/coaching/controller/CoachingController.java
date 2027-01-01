package com.sizylift.backend.coaching.controller;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.sizylift.backend.access.service.AccessPolicy;
import com.sizylift.backend.coaching.dto.CoachingDtos.CardRequest;
import com.sizylift.backend.coaching.dto.CoachingDtos.CardResponse;
import com.sizylift.backend.coaching.dto.CoachingDtos.CreateInviteRequest;
import com.sizylift.backend.coaching.dto.CoachingDtos.EnabledRequest;
import com.sizylift.backend.coaching.dto.CoachingDtos.ExerciseGoal;
import com.sizylift.backend.coaching.dto.CoachingDtos.PublicInviteResponse;
import com.sizylift.backend.coaching.repository.CoachingRepository;
import com.sizylift.backend.coaching.dto.CoachingDtos.InvitePreviewResponse;
import com.sizylift.backend.coaching.dto.CoachingDtos.InviteResponse;
import com.sizylift.backend.coaching.dto.CoachingDtos.LinkResponse;
import com.sizylift.backend.coaching.dto.CoachingDtos.OverviewResponse;
import com.sizylift.backend.coaching.entity.CoachingLink;
import com.sizylift.backend.coaching.service.CoachProfileService;
import com.sizylift.backend.coaching.service.CoachingService;
import com.sizylift.backend.identity.controller.AuthenticatedAccount;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Режим тренера, приглашения и связи (docs/coaching.md). */
@RestController
@RequestMapping("/api/v2/coaching")
public class CoachingController {

    /** Путь страницы приглашения без входа; открыт в SecurityConfiguration. */
    public static final String PUBLIC_INVITE_PATH = "/invites/{token}/public";

    private final AuthenticatedAccount authenticatedAccount;
    private final CoachingService coaching;
    private final CoachProfileService profiles;

    public CoachingController(AuthenticatedAccount authenticatedAccount, CoachingService coaching,
                              CoachProfileService profiles) {
        this.authenticatedAccount = authenticatedAccount;
        this.coaching = coaching;
        this.profiles = profiles;
    }

    @GetMapping
    public OverviewResponse overview(@AuthenticationPrincipal Jwt jwt) {
        var userId = userId(jwt);
        return overview(userId, coaching.overview(userId));
    }

    @PutMapping("/coach-mode")
    public OverviewResponse setCoachMode(@AuthenticationPrincipal Jwt jwt,
                                         @Valid @RequestBody EnabledRequest request) {
        var userId = userId(jwt);
        return overview(userId, coaching.setCoachMode(userId, request.enabled()));
    }

    @PostMapping("/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public InviteResponse createInvite(@AuthenticationPrincipal Jwt jwt,
                                       @RequestBody(required = false) CreateInviteRequest request) {
        var invite = coaching.createInvite(userId(jwt), request == null ? null : request.programId(),
                request == null ? null : request.name());
        return new InviteResponse(invite.token(), invite.expiresAt());
    }

    /**
     * Без входа (CR-02): ссылка одноразовая и живёт 7 дней, ответ — имя тренера, его фото и текст о себе, доступы и
     * состав.
     */
    @GetMapping(PUBLIC_INVITE_PATH)
    public PublicInviteResponse publicInvite(@PathVariable String token) {
        var invite = coaching.publicPreview(token);
        return new PublicInviteResponse(invite.coachName(), sorted(AccessPolicy.coachReadableTypes(false)),
                sorted(AccessPolicy.coachReadableTypes(true)), invite.program(),
                profiles.findForInvite(invite.coachId()).orElse(null));
    }

    @GetMapping("/links/{linkId}/card")
    public CardResponse card(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID linkId) {
        return card(coaching.card(userId(jwt), linkId));
    }

    @PutMapping("/links/{linkId}/card")
    public CardResponse saveCard(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID linkId,
                                 @Valid @RequestBody CardRequest request) {
        var targets = request.targetExerciseIds() == null ? null
                : request.targetExerciseIds().stream().distinct().toList();
        var goals = request.goals() == null ? null : request.goals().stream().map(String::strip).toList();
        var exerciseGoals = request.exerciseGoals() == null ? null : request.exerciseGoals().stream()
                .map(goal -> new CoachingRepository.ExerciseGoal(goal.exerciseId(), goal.weightGrams())).toList();
        return card(coaching.saveCard(userId(jwt), linkId, new CoachingRepository.Card(blank(request.notes()),
                request.startDate(), blank(request.startName()), targets, goals, exerciseGoals, null)));
    }

    private static CardResponse card(CoachingRepository.Card card) {
        return new CardResponse(card.notes(), card.startDate(), card.startName(), card.targetExerciseIds(),
                card.goals(), card.exerciseGoals().stream()
                        .map(goal -> new ExerciseGoal(goal.exerciseId(), goal.weightGrams())).toList(),
                card.updatedAt());
    }

    private static String blank(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    @GetMapping("/invites/{token}")
    public InvitePreviewResponse previewInvite(@AuthenticationPrincipal Jwt jwt, @PathVariable String token) {
        userId(jwt);
        var invite = coaching.preview(token);
        return new InvitePreviewResponse(invite.coachId(), coaching.displayName(invite.coachId()),
                invite.expiresAt(), sorted(AccessPolicy.coachReadableTypes(false)),
                sorted(AccessPolicy.coachReadableTypes(true)),
                profiles.findForInvite(invite.coachId()).orElse(null));
    }

    @GetMapping("/invites")
    public List<com.sizylift.backend.coaching.repository.CoachingRepository.PendingInvite> pendingInvites(
            @AuthenticationPrincipal Jwt jwt) {
        return coaching.pendingInvites(userId(jwt));
    }

    /** Новая ссылка того же приглашения; прежняя перестаёт работать (PWA-03). */
    @PostMapping("/invites/{id}/reissue")
    public InviteResponse reissueInvite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var invite = coaching.reissueInvite(userId(jwt), id);
        return new InviteResponse(invite.token(), invite.expiresAt());
    }

    @DeleteMapping("/invites/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeInvite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        coaching.revokeInvite(userId(jwt), id);
    }

    public record AcceptRequest(UUID replaceLinkId, Boolean healthAccess) {
    }

    @PostMapping("/invites/{token}/accept")
    public LinkResponse acceptInvite(@AuthenticationPrincipal Jwt jwt, @PathVariable String token,
                                     @RequestBody(required = false) AcceptRequest request) {
        var userId = userId(jwt);
        return link(userId, coaching.accept(userId, token, request == null ? null : request.replaceLinkId(),
                request != null && Boolean.TRUE.equals(request.healthAccess())));
    }

    @PutMapping("/links/{linkId}/health-access")
    public LinkResponse setHealthAccess(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID linkId,
                                        @Valid @RequestBody EnabledRequest request) {
        var userId = userId(jwt);
        return link(userId, coaching.setHealthAccess(userId, linkId, request.enabled()));
    }

    @DeleteMapping("/links/{linkId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void endLink(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID linkId) {
        coaching.end(userId(jwt), linkId);
    }

    private OverviewResponse overview(UUID userId, CoachingService.Overview overview) {
        return new OverviewResponse(overview.coachEnabled(),
                overview.coach() == null ? null : link(userId, overview.coach()),
                overview.athletes().stream().map(link -> link(userId, link)).toList(),
                profiles.find(userId).orElse(null));
    }

    private LinkResponse link(UUID userId, CoachingLink link) {
        var coach = link.coachId().equals(userId);
        var counterpart = coach ? link.athleteId() : link.coachId();
        return new LinkResponse(link.id(), link.coachId(), link.athleteId(), link.healthAccess(), link.createdAt(),
                link.endedAt(), coaching.displayName(counterpart),
                coach || !link.active() ? null : profiles.find(counterpart).orElse(null));
    }

    private static List<String> sorted(Set<String> types) {
        return types.stream().sorted().toList();
    }

    private UUID userId(Jwt jwt) {
        return authenticatedAccount.resolve(jwt).id();
    }
}
