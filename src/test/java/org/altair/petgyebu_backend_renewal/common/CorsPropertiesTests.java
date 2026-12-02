package org.altair.petgyebu_backend_renewal.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CorsPropertiesTests {

    @Test
    void wildcardOriginsFailFastWithoutEchoingValues() {
        for (String origin : List.of("*", "https://*.example.com", " * ")) {
            assertThatThrownBy(() -> new CorsProperties(List.of("https://ok.example.com", origin)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("petgyebu.cors.allowed-origins must not contain a wildcard");
        }
    }

    @Test
    void normalOriginsAreStrippedAndBlanksDropped() {
        assertThat(new CorsProperties(List.of(" https://a.example.com ", "")).allowedOrigins())
                .containsExactly("https://a.example.com");
        assertThat(new CorsProperties(null).allowedOrigins()).isEmpty();
    }
}
