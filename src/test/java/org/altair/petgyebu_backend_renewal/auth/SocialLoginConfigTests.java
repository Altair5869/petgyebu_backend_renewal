package org.altair.petgyebu_backend_renewal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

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
    void partiallyConfiguredTossHasNoRequestFactory() throws IOException {
        assertThat(SocialLoginConfig.tossRequestFactory(new SocialLoginProperties.Toss(pem("cert.pem"), "", BASE)))
                .isNull();
        assertThat(SocialLoginConfig.tossRequestFactory(new SocialLoginProperties.Toss("", pem("key.pem"), BASE)))
                .isNull();
    }

    @Test
    void validPemPairBuildsRequestFactory() throws IOException {
        var toss = new SocialLoginProperties.Toss(pem("cert.pem"), pem("key.pem"), BASE);

        assertThat(SocialLoginConfig.tossRequestFactory(toss)).isNotNull();
    }

    @Test
    void invalidPemFailsFastWithoutLeakingSecretsInAnyCause() throws IOException {
        String cert = pem("cert.pem");
        String truncatedKey = "-----BEGIN PRIVATE KEY-----\nSECRETBODYTRUNCATED";
        String brokenBody = "-----BEGIN PRIVATE KEY-----\nSECRETBROKENBODY!!!\n-----END PRIVATE KEY-----";
        String[][] cases = {
                {cert, "no-header-SECRETKEY"},
                {"no-header-SECRETCERT", pem("key.pem")},
                {cert, truncatedKey},
                {cert, brokenBody},
                {"-----BEGIN CERTIFICATE-----\nSECRETBROKENCERT!!!\n-----END CERTIFICATE-----", pem("key.pem")},
        };
        for (String[] c : cases) {
            var toss = new SocialLoginProperties.Toss(c[0], c[1], BASE);
            Throwable thrown = catchThrowable(() -> SocialLoginConfig.tossRequestFactory(toss));
            assertThat(thrown).isInstanceOf(IllegalStateException.class);
            for (Throwable t = thrown; t != null; t = t.getCause()) {
                assertThat(String.valueOf(t.getMessage())).doesNotContain("SECRET");
                assertThat(t.toString()).doesNotContain("SECRET");
            }
        }
    }
}
