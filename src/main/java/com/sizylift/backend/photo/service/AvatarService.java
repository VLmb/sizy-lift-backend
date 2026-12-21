package com.sizylift.backend.photo.service;

import java.util.UUID;

import com.sizylift.backend.photo.dto.AvatarVersion;
import com.sizylift.backend.photo.repository.AvatarRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AvatarService {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final AvatarRepository avatars;

    public AvatarService(AvatarRepository avatars) {
        this.avatars = avatars;
    }

    public AvatarVersion state(UUID owner) {
        return avatars.state(owner).orElse(new AvatarVersion(null, true));
    }

    public byte[] read(UUID owner, UUID version) {
        return avatars.read(owner, version).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public AvatarVersion replace(UUID owner, UUID base, byte[] jpeg) {
        if (jpeg != null) {
            if (jpeg.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE);
            WorkoutPhotoService.jpegDimensions(jpeg);
        }
        var version = UUID.randomUUID();
        if (!avatars.replace(owner, base, version, jpeg)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return new AvatarVersion(version, jpeg == null);
    }
}
