package org.altair.petgyebu_backend_renewal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

class TossAnonKeyVerifierTests {

    private static final String PATH = "/api-partner/v1/apps-in-toss/users/anon-key/exchange";

    private FakeProviderServer toss;

    @BeforeEach
    void startServer() throws IOException {
        toss = FakeProviderServer.start();
    }

    @AfterEach
    void stopServer() {
        toss.close();
    }

    private static ClientHttpRequestFactory plainFactory(Duration read) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(read);
        return factory;
    }

    private TossAnonKeyVerifier verifier() {
        return new TossAnonKeyVerifier(toss.uri(), plainFactory(Duration.ofMillis(500)));
    }

    private void assertUnavailable(String code) {
        assertThatThrownBy(() -> verifier().verify(code)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.code()).isEqualTo("SOCIAL_LOGIN_UNAVAILABLE");
        });
    }

    @Test
    void returnsAnonKeyFromExchange() {
        toss.respond(200, "{\"resultType\":\"SUCCESS\",\"success\":{\"anonKey\":\"anon-123\"}}");

        assertThat(verifier().verify("code-1")).isEqualTo("anon-123");
        assertThat(toss.lastPath()).isEqualTo(PATH);
        assertThat(toss.lastBody(PATH)).isEqualTo("{\"code\":\"code-1\"}");
    }

    @Test
    void invalidCodeIsFailed() {
        toss.respond(200, "{\"resultType\":\"FAIL\",\"error\":{\"errorCode\":\"4011\",\"reason\":\"x\"}}");

        assertThatThrownBy(() -> verifier().verify("bad")).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(e.code()).isEqualTo("SOCIAL_LOGIN_FAILED");
        });
    }

    @Test
    void rateLimitAndOtherFailuresAreUnavailable() {
        toss.respond(200, "{\"resultType\":\"FAIL\",\"error\":{\"errorCode\":\"4095\",\"reason\":\"x\"}}");
        assertUnavailable("c");
        toss.respond(200, "{\"resultType\":\"INTERNAL_ERROR\"}");
        assertUnavailable("c");
        toss.respond(400, "{\"resultType\":\"FAIL\"}");
        assertUnavailable("c");
        toss.respond(500, "{}");
        assertUnavailable("c");
    }

    @Test
    void successWithoutAnonKeyIsUnavailable() {
        toss.respond(200, "{\"resultType\":\"SUCCESS\",\"success\":null}");
        assertUnavailable("c");
        toss.respond(200, "{\"resultType\":\"SUCCESS\",\"success\":{\"anonKey\":\"\"}}");
        assertUnavailable("c");
        toss.respond(200, "{\"resultType\":\"SUCCESS\",\"success\":{}}");
        assertUnavailable("c");
    }

    @Test
    void slowServerTimesOutAsUnavailable() {
        toss.respond(200, "{\"resultType\":\"SUCCESS\",\"success\":{\"anonKey\":\"anon-123\"}}");
        toss.delay(Duration.ofSeconds(2));

        assertUnavailable("c");
    }

    @Test
    void unconfiguredIsUnavailableWithoutCalling() {
        TossAnonKeyVerifier unconfigured = new TossAnonKeyVerifier(toss.uri(), null);

        assertThatThrownBy(() -> unconfigured.verify("c")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(toss.requestCount()).isZero();
    }

    @Test
    void codeWithControlCharactersIsFailedWithoutCalling() {
        assertThatThrownBy(() -> verifier().verify("a\nb")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED));
        assertThat(toss.requestCount()).isZero();
    }
}
