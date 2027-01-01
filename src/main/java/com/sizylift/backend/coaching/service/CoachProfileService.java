package com.sizylift.backend.coaching.service;

import java.util.Optional;
import java.util.UUID;

import com.sizylift.backend.coaching.dto.CoachProfileDtos.CoachProfileRequest;
import com.sizylift.backend.coaching.dto.CoachProfileDtos.CoachProfileResponse;
import com.sizylift.backend.coaching.dto.CoachProfileDtos.Contacts;
import com.sizylift.backend.coaching.dto.CoachProfileDtos.InviteProfileResponse;
import com.sizylift.backend.coaching.repository.CoachProfileRepository;
import com.sizylift.backend.coaching.repository.CoachProfileRepository.Details;
import com.sizylift.backend.coaching.repository.CoachingRepository;
import com.sizylift.backend.photo.service.JpegFile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.sizylift.backend.coaching.dto.CoachProfileDtos.PHOTOS_MAX;

/**
 * Профиль тренера: фото, контакты и текст о себе. Контакты видят только подопечные; фото и текст — ещё и тот,
 * кому тренер отправил приглашение.
 */
@Service
public class CoachProfileService {

    private final CoachProfileRepository profiles;
    private final CoachingRepository coaching;
    private final CoachingService links;

    CoachProfileService(CoachProfileRepository profiles, CoachingRepository coaching, CoachingService links) {
        this.profiles = profiles;
        this.coaching = coaching;
        this.links = links;
    }

    /** Пусто, пока тренер ничего не заполнил. */
    public Optional<CoachProfileResponse> find(UUID coachId) {
        var photoIds = profiles.photoIds(coachId);
        var details = profiles.find(coachId).orElse(new Details(null, null, null, null));
        if (photoIds.isEmpty() && details.equals(new Details(null, null, null, null))) {
            return Optional.empty();
        }
        return Optional.of(new CoachProfileResponse(details.about(),
                new Contacts(details.telegram(), details.phone(), details.email()), photoIds));
    }

    /** То же для приглашённого, который ещё не стал подопечным. */
    public Optional<InviteProfileResponse> findForInvite(UUID coachId) {
        return find(coachId).map(profile -> new InviteProfileResponse(profile.about(), profile.photoIds()))
                .filter(profile -> profile.about() != null || !profile.photoIds().isEmpty());
    }

    /** Сохраняет профиль целиком; фото, которых нет в списке, удаляются. */
    @Transactional
    public Optional<CoachProfileResponse> save(UUID coachId, CoachProfileRequest request) {
        requireCoachMode(coachId);
        var contacts = request.contacts() == null ? new Contacts(null, null, null) : request.contacts();
        var photoIds = request.photoIds().stream().distinct().toList();
        coaching.lockAccount(coachId);
        profiles.save(coachId, new Details(CoachContacts.blank(request.about()),
                CoachContacts.telegram(contacts.telegram()), CoachContacts.phone(contacts.phone()),
                CoachContacts.email(contacts.email())));
        if (!profiles.arrangePhotos(coachId, photoIds)) {
            throw new CoachingExceptions.InvalidRequest();
        }
        return find(coachId);
    }

    /** Фото попадёт в профиль, когда тренер его сохранит. */
    @Transactional
    public UUID uploadPhoto(UUID coachId, byte[] jpeg) {
        requireCoachMode(coachId);
        var clean = JpegFile.withoutMetadata(jpeg);
        var id = UUID.randomUUID();
        coaching.lockAccount(coachId);
        profiles.insertPhoto(coachId, id, clean, PHOTOS_MAX);
        return id;
    }

    /** Своё фото или фото нынешнего тренера; остальным — 404. */
    public byte[] photo(UUID userId, UUID photoId) {
        return profiles.readOwn(userId, photoId).or(() -> profiles.readAsAthlete(userId, photoId))
                .orElseThrow(CoachingExceptions.NotFound::new);
    }

    /** Фото пригласившего тренера, пока приглашение действует. */
    public byte[] invitePhoto(String token, UUID photoId) {
        return profiles.readPlaced(links.preview(token).coachId(), photoId)
                .orElseThrow(CoachingExceptions.NotFound::new);
    }

    private void requireCoachMode(UUID userId) {
        if (!coaching.coachEnabled(userId)) {
            throw new CoachingExceptions.Forbidden();
        }
    }
}
