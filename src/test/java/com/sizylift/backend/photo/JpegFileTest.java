package com.sizylift.backend.photo;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import com.sizylift.backend.photo.service.JpegFile;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Метаданные снимка не уходят к тем, кому его показывают. */
class JpegFileTest {

    private static final int EXIF = 0xE1;
    private static final int COLOR_PROFILE = 0xE2;
    private static final int COMMENT = 0xFE;

    @Test
    void dropsExifAndCommentsButKeepsThePictureAndItsColors() throws Exception {
        var plain = jpeg();
        var tagged = withSegment(withSegment(withSegment(plain, EXIF, "Exif GPS 55.75 37.61"), COMMENT, "дома"),
                COLOR_PROFILE, "ICC_PROFILE");

        var clean = JpegFile.withoutMetadata(tagged);

        assertThat(new String(clean, StandardCharsets.UTF_8)).doesNotContain("GPS", "дома").contains("ICC_PROFILE");
        assertThat(ImageIO.read(new ByteArrayInputStream(clean)).getWidth()).isEqualTo(24);
        assertThat(JpegFile.withoutMetadata(plain)).isEqualTo(plain);
    }

    @Test
    void refusesACutFile() throws Exception {
        var plain = jpeg();
        assertThatThrownBy(() -> JpegFile.withoutMetadata(Arrays.copyOf(plain, 30)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> JpegFile.withoutMetadata(new byte[0])).isInstanceOf(ResponseStatusException.class);
    }

    private static byte[] withSegment(byte[] jpeg, int kind, String text) {
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        var length = bytes.length + 2;
        var result = new ByteArrayOutputStream();
        result.write(jpeg, 0, 2);
        result.write(0xFF);
        result.write(kind);
        result.write(length >> 8);
        result.write(length & 0xFF);
        result.write(bytes, 0, bytes.length);
        result.write(jpeg, 2, jpeg.length - 2);
        return result.toByteArray();
    }

    private static byte[] jpeg() throws Exception {
        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(24, 10, BufferedImage.TYPE_INT_RGB), "jpeg", buffer);
        return buffer.toByteArray();
    }
}
