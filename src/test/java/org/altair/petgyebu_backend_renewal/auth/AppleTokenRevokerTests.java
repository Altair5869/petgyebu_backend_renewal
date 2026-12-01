package org.altair.petgyebu_backend_renewal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AppleTokenRevokerTests {

    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String BUNDLE_ID = "com.altair.petgyebu";
    private static final String SUB = "001234.abcd";

    private FakeProviderServer apple;
    private RSAKey idTokenKey;
    private String pem;

    @BeforeEach
    void setUp() throws Exception {
        idTokenKey = new RSAKeyGenerator(2048).keyID("apple-k1").generate();
        pem = AppleClientSecretTests.pem(new ECKeyGenerator(Curve.P_256).generate());
        apple = FakeProviderServer.start();
        apple.respond("/auth/keys", 200, new JWKSet(idTokenKey.toPublicJWK()).toString());
        apple.respond("/auth/token", 200, tokenResponse(idToken(idTokenKey, SUB)));
        apple.respond("/auth/revoke", 200, "");
    }

    @AfterEach
    void stopServer() {
        apple.close();
    }

    private AppleTokenRevoker revoker(AppleClientSecret secret) {
        JwksIdTokenVerifier verifier = new JwksIdTokenVerifier("Apple", apple.uri().resolve("/auth/keys"),
                Set.of("https://appleid.apple.com"), List.of(BUNDLE_ID), CLOCK,
                Duration.ofSeconds(2), Duration.ofMillis(500));
        return new AppleTokenRevoker(apple.uri(), BUNDLE_ID, secret, verifier,
                Duration.ofSeconds(2), Duration.ofMillis(500));
    }

    private AppleTokenRevoker revoker() {
        return revoker(new AppleClientSecret("TEAM123", BUNDLE_ID, "KEY456", pem, CLOCK));
    }

    private static String idToken(RSAKey signingKey, String sub) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://appleid.apple.com")
                .audience(BUNDLE_ID)
                .subject(sub)
                .issueTime(Date.from(NOW.minusSeconds(10)))
                .expirationTime(Date.from(NOW.plusSeconds(600)))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
                claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static String tokenResponse(String idToken) {
        return "{\"access_token\":\"a1\",\"token_type\":\"Bearer\",\"expires_in\":3600,"
                + "\"refresh_token\":\"r1\",\"id_token\":\"" + idToken + "\"}";
    }

    private static Map<String, String> form(String body) {
        return Arrays.stream(body.split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(kv -> URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                        kv -> kv.length < 2 ? "" : URLDecoder.decode(kv[1], StandardCharsets.UTF_8)));
    }

    @Test
    void revokesRefreshTokenAfterExchangingCodeForMatchingSub() {
        revoker().revoke("c1", SUB);

        Map<String, String> token = form(apple.lastBody("/auth/token"));
        assertThat(token).containsEntry("client_id", BUNDLE_ID)
                .containsEntry("code", "c1")
                .containsEntry("grant_type", "authorization_code")
                .containsKey("client_secret");
        assertThat(token.get("client_secret")).isNotBlank();

        Map<String, String> revoke = form(apple.lastBody("/auth/revoke"));
        assertThat(revoke).containsEntry("client_id", BUNDLE_ID)
                .containsEntry("token", "r1")
                .containsEntry("token_type_hint", "refresh_token")
                .containsKey("client_secret");
        assertThat(apple.requestCount("/auth/revoke")).isEqualTo(1);
    }

    @Test
    void invalidGrantIsReauthFailed() {
        apple.respond("/auth/token", 400, "{\"error\":\"invalid_grant\"}");

        assertReauthFailed(() -> revoker().revoke("c1", SUB));
        assertThat(apple.requestCount("/auth/revoke")).isZero();
    }

    @Test
    void otherClientErrorOnTokenIsUnavailable() {
        apple.respond("/auth/token", 400, "{\"error\":\"invalid_client\"}");

        assertUnavailable(() -> revoker().revoke("c1", SUB));
        assertThat(apple.requestCount("/auth/revoke")).isZero();
    }

    @Test
    void subMismatchIsReauthFailedAndDoesNotRevoke() throws Exception {
        apple.respond("/auth/token", 200, tokenResponse(idToken(idTokenKey, "someone-else")));

        assertReauthFailed(() -> revoker().revoke("c1", SUB));
        assertThat(apple.requestCount("/auth/revoke")).isZero();
    }

    @Test
    void badIdTokenIsReauthFailed() throws Exception {
        RSAKey otherKey = new RSAKeyGenerator(2048).keyID("apple-k1").generate();
        apple.respond("/auth/token", 200, tokenResponse(idToken(otherKey, SUB)));

        assertReauthFailed(() -> revoker().revoke("c1", SUB));
        assertThat(apple.requestCount("/auth/revoke")).isZero();
    }

    @Test
    void jwksOutageWhileVerifyingIsUnavailable() {
        apple.respond("/auth/keys", 500, "{}");

        assertUnavailable(() -> revoker().revoke("c1", SUB));
        assertThat(apple.requestCount("/auth/revoke")).isZero();
    }

    @Test
    void missingTokensInResponseIsUnavailable() {
        apple.respond("/auth/token", 200, "{\"access_token\":\"a1\"}");

        assertUnavailable(() -> revoker().revoke("c1", SUB));
        assertThat(apple.requestCount("/auth/revoke")).isZero();
    }

    @Test
    void appleServerErrorOnTokenIsUnavailable() {
        apple.respond("/auth/token", 500, "{}");

        assertUnavailable(() -> revoker().revoke("c1", SUB));
        assertThat(apple.requestCount("/auth/revoke")).isZero();
    }

    @Test
    void revokeFailureIsUnavailable() {
        apple.respond("/auth/revoke", 400, "{\"error\":\"invalid_request\"}");

        assertUnavailable(() -> revoker().revoke("c1", SUB));
    }

    @Test
    void timeoutIsUnavailable() {
        apple.delay(Duration.ofSeconds(1));

        assertUnavailable(() -> revoker().revoke("c1", SUB));
    }

    @Test
    void missingKeyConfigIsUnavailableWithoutCallingApple() {
        assertUnavailable(() -> revoker(new AppleClientSecret("TEAM123", BUNDLE_ID, "KEY456", "", CLOCK))
                .revoke("c1", SUB));
        assertUnavailable(() -> revoker(new AppleClientSecret("", BUNDLE_ID, "KEY456", pem, CLOCK))
                .revoke("c1", SUB));
        assertThat(apple.requestCount()).isZero();
    }

    private static void assertReauthFailed(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.code()).isEqualTo("APPLE_REAUTH_FAILED");
            assertThat(e.getMessage()).isEqualTo("Apple 재인증을 확인할 수 없습니다.");
        });
    }

    private static void assertUnavailable(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.code()).isEqualTo("SOCIAL_LOGIN_UNAVAILABLE");
        });
    }
}
