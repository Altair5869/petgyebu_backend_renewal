package org.altair.petgyebu_backend_renewal.photoscan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PhotoScanPropertiesTests {

    @Test
    void stripsSurroundingWhitespaceAndNewlineFromKey() {
        assertThat(new PhotoScanProperties(" sk-ant-test\n", null, 0).apiKey()).isEqualTo("sk-ant-test");
    }

    @Test
    void whitespaceOnlyOrNullKeyCountsAsMissing() {
        for (String key : new String[] {"\n", "  \t", "", null}) {
            PhotoScanProperties properties = new PhotoScanProperties(key, null, 0);
            assertThat(properties.apiKey()).isEmpty();
            assertThatThrownBy(() -> new ClaudePhotoReader(properties).read(new byte[1], "image/jpeg",
                    LocalDate.of(2026, 10, 13))).isInstanceOf(PhotoReaderUnavailableException.class);
        }
    }
}
