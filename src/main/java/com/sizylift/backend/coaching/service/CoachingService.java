package com.sizylift.backend.coaching.service;

import java.time.Clock;
import com.sizylift.backend.web.repository.ProgramArchiveRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.sizylift.backend.access.service.AccessPolicy;
import com.sizylift.backend.coaching.entity.CoachingInvite;
import com.sizylift.backend.coaching.entity.CoachingLink;
import com.sizylift.backend.coaching.repository.CoachingRepository;
import com.sizylift.backend.coaching.service.CoachingMetrics.Event;
import com.sizylift.backend.inbox.service.CoachInboxRecorder;
import com.sizylift.backend.notifications.entity.NotificationKind;
import com.sizylift.backend.notifications.service.NotificationQueue;
import com.sizylift.backend.publication.repository.PublishedAggregateRepository;
import com.sizylift.backend.publication.repository.ProgramDecisionRepository;
import com.sizylift.backend.publication.service.AggregateType;
import com.sizylift.backend.sync.service.FeedMaintenance;
import com.sizylift.backend.sync.service.FeedMaintenance.Operation;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Режим тренера, приглашения и связи (ADR-0007, раздел 5). Каждая операция со связью сначала берёт
 * исключительную блокировку аккаунта подопечного: запись его данных берёт разделяемую, поэтому фан-аут
 * в ленты не видит связь наполовину изменённой.
 */
@Service
public class CoachingService {

    static final Duration INVITE_TTL = Duration.ofDays(7);
    static final int MAX_INVITE_NAME = 200;

    private final CoachingRepository coaching;
    private final PublishedAggregateRepository aggregates;
    private final FeedMaintenance feeds;
    private final InviteTokens tokens;
    private final TransactionTemplate transactions;
    private final CoachingMetrics metrics;
    private final NotificationQueue notifications;
    private final Clock clock;
    private final ProgramArchiveRepository archives;
    private final CoachInboxRecorder inbox;
    private final CoachProgramCopies programs;
    private final ProgramDecisionRepository decisions;

    CoachingService(CoachingRepository coaching, PublishedAggregateRepository aggregates, FeedMaintenance feeds,
                    InviteTokens tokens, TransactionTemplate transactions, CoachingMetrics metrics,
                    NotificationQueue notifications, Clock clock,
                    ProgramArchiveRepository archives, CoachInboxRecorder inbox, CoachProgramCopies programs,
                    ProgramDecisionRepository decisions) {
        this.coaching = coaching;
        this.aggregates = aggregates;
        this.feeds = feeds;
        this.tokens = tokens;
        this.transactions = transactions;
        this.metrics = metrics;
        this.notifications = notifications;
        this.clock = clock;
        this.archives = archives;
        this.inbox = inbox;
        this.programs = programs;
        this.decisions = decisions;
    }

    public Overview overview(UUID userId) {
        return new Overview(coaching.coachEnabled(userId), coaching.activeAsAthlete(userId).orElse(null),
                coaching.activeAsCoach(userId));
    }

    /** Выключение режима запрещает новые приглашения; существующие связи остаются. */
    public Overview setCoachMode(UUID userId, boolean enabled) {
        coaching.setCoachMode(userId, enabled);
        return overview(userId);
    }

    public CreatedInvite createInvite(UUID coachId) {
        return createInvite(coachId, null, null);
    }

    /**
     * {@code programId} — необязательная своя программа тренера (CR-02); чужая или удалённая — 404.
     * {@code name} — необязательное имя приглашения для списка ожидающих.
     */
    public CreatedInvite createInvite(UUID coachId, UUID programId, String name) {
        var label = name == null || name.isBlank() ? null : name.strip();
        if (label != null && label.length() > MAX_INVITE_NAME) {
            throw new CoachingExceptions.InvalidRequest();
        }
        if (!coaching.coachEnabled(coachId)) {
            throw new CoachingExceptions.Forbidden();
        }
        if (programId != null && programs.own(coachId, programId).isEmpty()) {
            throw new CoachingExceptions.NotFound();
        }
        var token = tokens.generate();
        var expiresAt = clock.instant().plus(INVITE_TTL);
        coaching.insertInvite(coachId, tokens.hash(token), expiresAt, programId, label);
        metrics.count(Event.INVITE_CREATED);
        return new CreatedInvite(token, expiresAt);
    }

    /** Что увидит подопечный до принятия: кто приглашает и до какого срока. */
    public CoachingInvite preview(String token) {
        var invite = findInvite(token).orElseThrow(CoachingExceptions.NotFound::new);
        if (!invite.usableAt(clock.instant())) {
            throw new CoachingExceptions.InviteGone();
        }
        return invite;
    }

    /**
     * Страница приглашения до входа (CR-02): имя тренера и состав привязанной программы, если она ещё есть.
     * Использованное, отозванное или истёкшее приглашение — 410, как и при просмотре после входа.
     */
    public PublicInvite publicPreview(String token) {
        var invite = preview(token);
        var program = invite.programId() == null ? null
                : programs.own(invite.coachId(), invite.programId()).map(programs::preview).orElse(null);
        return new PublicInvite(invite.coachId(), displayName(invite.coachId()), program);
    }

    /** Создаёт связь и засевает ленту тренера всем, что он видит у подопечного. */
    public CoachingLink accept(UUID athleteId, String token) {
        return accept(athleteId, token, null, false);
    }

    public List<CoachingRepository.PendingInvite> pendingInvites(UUID coachId) {
        return coaching.pendingInvites(coachId);
    }

    /**
     * Новая ссылка для ожидающего приглашения (PWA-03): токен показывается один раз и не хранится, поэтому
     * повторно раскрыть прежнюю ссылку нельзя. Прежняя ссылка перестаёт работать сразу, срок отсчитывается
     * заново, имя и программа приглашения сохраняются. Приглашение по-прежнему одноразовое: после принятия
     * любая его ссылка отвечает 410.
     */
    public CreatedInvite reissueInvite(UUID coachId, UUID id) {
        var token = tokens.generate();
        var expiresAt = clock.instant().plus(INVITE_TTL);
        if (!coaching.reissueInvite(coachId, id, tokens.hash(token), expiresAt)) {
            throw new CoachingExceptions.NotFound();
        }
        metrics.count(Event.INVITE_REISSUED);
        return new CreatedInvite(token, expiresAt);
    }

    public void revokeInvite(UUID coachId, UUID id) {
        if (!coaching.revokeInvite(coachId, id)) {
            throw new CoachingExceptions.NotFound();
        }
    }

    /** Смена тренера, передача программ и согласие на травмы — одна транзакция. */
    public CoachingLink accept(UUID athleteId, String token, UUID replaceLinkId, boolean healthAccess) {
        if (!tokens.wellFormed(token)) {
            throw new CoachingExceptions.NotFound();
        }
        try {
            return transactions.execute(status -> {
                coaching.lockAccount(athleteId);
                var invite = coaching.lockInvite(tokens.hash(token)).orElseThrow(CoachingExceptions.NotFound::new);
                if (!invite.usableAt(clock.instant())) {
                    throw new CoachingExceptions.InviteGone();
                }
                if (invite.coachId().equals(athleteId)) {
                    throw new CoachingExceptions.Conflict();
                }
                var current = coaching.activeAsAthlete(athleteId);
                if (current.isPresent()) {
                    if (!current.get().id().equals(replaceLinkId)) {
                        throw new CoachingExceptions.Conflict();
                    }
                    end(athleteId, current.get().id());
                } else if (replaceLinkId != null) {
                    throw new CoachingExceptions.Conflict();
                }
                var link = coaching.insertLink(invite.coachId(), athleteId);
                if (healthAccess) {
                    coaching.setHealthAccess(link.id(), true);
                    link = coaching.lockLink(link.id());
                }
                coaching.acceptInvite(invite.id(), athleteId);
                feeds.apply(List.of(new FeedMaintenance.Seed(link.coachId(), athleteId,
                        AccessPolicy.coachVisibleTypes(healthAccess))));
                notifications.enqueue(link.coachId(), NotificationKind.INVITE_ACCEPTED, link.id(),
                        Map.of(NotificationQueue.LINK_ID, link.id().toString(),
                                NotificationQueue.ACTOR_ID, athleteId.toString()));
                inbox.inviteAccepted(link.id());
                copyInvitedProgram(invite, athleteId);
                metrics.count(Event.LINK_CREATED);
                return link;
            });
        } catch (DuplicateKeyException e) {
            throw new CoachingExceptions.Conflict();
        }
    }

    /** Разрешение на травмы меняет только подопечный. */
    public CoachingLink setHealthAccess(UUID callerId, UUID linkId, boolean enabled) {
        var found = participantLink(callerId, linkId);
        if (!found.athleteId().equals(callerId)) {
            throw new CoachingExceptions.Forbidden();
        }
        return transactions.execute(status -> {
            coaching.lockAccount(found.athleteId());
            var link = coaching.lockLink(linkId);
            if (!link.active()) {
                throw new CoachingExceptions.Conflict();
            }
            if (link.healthAccess() == enabled) {
                return link;
            }
            coaching.setHealthAccess(linkId, enabled);
            Operation operation = enabled
                    ? new FeedMaintenance.Seed(link.coachId(), link.athleteId(), AccessPolicy.HEALTH)
                    : new FeedMaintenance.Revoke(link.coachId(), link.athleteId(), AccessPolicy.HEALTH);
            feeds.apply(List.of(operation));
            metrics.count(enabled ? Event.HEALTH_GRANTED : Event.HEALTH_REVOKED);
            return coaching.lockLink(linkId);
        });
    }

    /**
     * Разрыв любой стороной: тренеру — {@code revoke} по всем данным подопечного, программы тренера переходят
     * подопечному (автор сбрасывается, новая ревизия в его ленту), тихие черновики тренера удаляются.
     * Повторный разрыв ничего не меняет.
     */
    public void end(UUID callerId, UUID linkId) {
        var found = participantLink(callerId, linkId);
        transactions.executeWithoutResult(status -> {
            coaching.lockAccount(found.athleteId());
            var link = coaching.lockLink(linkId);
            if (!link.active()) {
                return;
            }
            coaching.endLink(linkId);
            programs.discardDrafts(link.coachId(), link.athleteId());
            var operations = new ArrayList<Operation>();
            var archived = archives.heads(link.athleteId());
            for (var program : aggregates.transferToOwner(link.athleteId(), AggregateType.PROGRAM, link.coachId())) {
                var athlete = link.athleteId();
                var id = program.aggregateId();
                decisions.keepUnacceptedAsDraft(athlete, id);
                if (decisions.delete(athlete, id)) {
                    var rev = aggregates.retire(athlete, AggregateType.PROGRAM_DECISION, id);
                    operations.add(new FeedMaintenance.Upsert(athlete, athlete, AggregateType.PROGRAM_DECISION,
                            id, rev, true));
                }
                if (program.deleted() && archived.containsKey(program.aggregateId())) {
                    archives.transfer(link.athleteId(), program.aggregateId(), archived.get(program.aggregateId()),
                            program.revision());
                }
                operations.add(new FeedMaintenance.Upsert(link.athleteId(), link.athleteId(), AggregateType.PROGRAM,
                        program.aggregateId(), program.revision(), program.deleted()));
            }
            operations.add(new FeedMaintenance.Revoke(link.coachId(), link.athleteId(),
                    AccessPolicy.coachVisibleTypes(true)));
            feeds.apply(operations);
            metrics.count(Event.LINK_ENDED);
        });
    }

    /** Привязанная к приглашению программа становится тихим черновиком тренера у подопечного (CR-02). */
    private void copyInvitedProgram(CoachingInvite invite, UUID athleteId) {
        if (invite.programId() != null) {
            programs.own(invite.coachId(), invite.programId())
                    .ifPresent(template -> programs.createDraft(invite.coachId(), athleteId, invite.programId(),
                            template));
        }
    }

    /** Карточка подопечного (CR-18): только тренер активной связи; после разрыва — 404. */
    public CoachingRepository.Card card(UUID coachId, UUID linkId) {
        return coaching.card(coachLink(coachId, linkId).id());
    }

    /** Цели {@code null} — клиент их не прислал: остаются прежними. */
    public CoachingRepository.Card saveCard(UUID coachId, UUID linkId, CoachingRepository.Card card) {
        var link = coachLink(coachId, linkId);
        var saved = coaching.card(link.id());
        coaching.updateCard(link.id(), new CoachingRepository.Card(card.notes(), card.startDate(),
                card.startName(), card.targetExerciseIds(), card.goals() == null ? saved.goals() : card.goals(),
                card.exerciseGoals() == null ? saved.exerciseGoals() : card.exerciseGoals(), clock.instant()));
        return coaching.card(link.id());
    }

    private CoachingLink coachLink(UUID coachId, UUID linkId) {
        return coaching.findLink(linkId).filter(link -> link.coachId().equals(coachId) && link.active())
                .orElseThrow(CoachingExceptions.NotFound::new);
    }

    public String displayName(UUID userId) {
        return coaching.displayName(userId);
    }

    private CoachingLink participantLink(UUID callerId, UUID linkId) {
        return coaching.findLink(linkId).filter(link -> link.involves(callerId))
                .orElseThrow(CoachingExceptions.NotFound::new);
    }

    private Optional<CoachingInvite> findInvite(String token) {
        return tokens.wellFormed(token) ? coaching.findInvite(tokens.hash(token)) : Optional.empty();
    }

    /** {@code token} отдаётся только создателю один раз; в базе его нет. */
    public record CreatedInvite(String token, Instant expiresAt) {
    }

    public record Overview(boolean coachEnabled, CoachingLink coach, List<CoachingLink> athletes) {
    }

    /** Страница приглашения до входа; {@code coachId} наружу не отдаётся. */
    public record PublicInvite(UUID coachId, String coachName, CoachProgramCopies.Preview program) {
    }
}
