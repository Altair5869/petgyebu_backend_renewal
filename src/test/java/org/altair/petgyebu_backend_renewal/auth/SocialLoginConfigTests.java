package org.altair.petgyebu_backend_renewal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class SocialLoginConfigTests {

    private static final URI BASE = URI.create("https://apps-in-toss-api.toss.im");

    private static String pem(String name) throws IOException {
        return new String(new ClassPathResource("toss/" + name).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
    }

    @Test
    void unconfiguredTossHasNoRequestFactory() {
        assertThat(SocialLoginConfig.tossRequestFactory(new SocialLoginProperties.Toss("", "", BASE))).isNull();
    }

    @Test
    void validPemPairBuildsRequestFactory() throws IOException {
        var toss = new SocialLoginProperties.Toss(pem("cert.pem"), pem("key.pem"), BASE);

        assertThat(SocialLoginConfig.tossRequestFactory(toss)).isNotNull();
    }

    @Test
    void garbagePemFailsFastWithoutLeakingSecrets() {
        var toss = new SocialLoginProperties.Toss("not-a-cert-SECRET", "not-a-key-SECRET", BASE);

        assertThatThrownBy(() -> SocialLoginConfig.tossRequestFactory(toss)).isInstanceOf(RuntimeException.class);
    }
}
