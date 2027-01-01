package com.sizylift.backend.photo.service;

import java.io.ByteArrayOutputStream;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Проверка и очистка JPEG, который увидит не только его владелец. */
public final class JpegFile {

    public static final int MAX_BYTES = 2 * 1024 * 1024;

    private static final int MARKER = 0xFF;
    private static final int START_OF_SCAN = 0xDA;
    private static final int APP_FIRST = 0xE1;
    private static final int APP_LAST = 0xEF;
    private static final int APP_COLOR_PROFILE = 0xE2;
    private static final int APP_ADOBE = 0xEE;
    private static final int COMMENT = 0xFE;
    private static final int SIGNATURE_BYTES = 2;
    private static final int LENGTH_BYTES = 2;
    private static final int BYTE_BITS = 8;

    private JpegFile() {
    }

    /**
     * Убирает EXIF, XMP и комментарии: в них бывают координаты съёмки. Остаются цветовой профиль и метка Adobe,
     * без которых цвета читаются неверно. Не JPEG — 415, слишком большой — 413.
     */
    public static byte[] withoutMetadata(byte[] jpeg) {
        if (jpeg.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE);
        }
        WorkoutPhotoService.jpegDimensions(jpeg);
        var clean = new ByteArrayOutputStream(jpeg.length);
        clean.write(jpeg, 0, SIGNATURE_BYTES);
        var at = SIGNATURE_BYTES;
        while (at + SIGNATURE_BYTES + LENGTH_BYTES <= jpeg.length) {
            if (unsigned(jpeg[at]) != MARKER) {
                throw invalid();
            }
            var kind = unsigned(jpeg[at + 1]);
            if (kind == MARKER) {
                at++;
                continue;
            }
            if (kind == START_OF_SCAN) {
                clean.write(jpeg, at, jpeg.length - at);
                return clean.toByteArray();
            }
            var length = SIGNATURE_BYTES + (unsigned(jpeg[at + 2]) << BYTE_BITS) + unsigned(jpeg[at + 3]);
            if (length < SIGNATURE_BYTES + LENGTH_BYTES || at + length > jpeg.length) {
                throw invalid();
            }
            if (!metadata(kind)) {
                clean.write(jpeg, at, length);
            }
            at += length;
        }
        throw invalid();
    }

    private static boolean metadata(int kind) {
        return kind == COMMENT
                || kind >= APP_FIRST && kind <= APP_LAST && kind != APP_COLOR_PROFILE && kind != APP_ADOBE;
    }

    private static int unsigned(byte value) {
        return value & MARKER;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Invalid JPEG photo");
    }
}
