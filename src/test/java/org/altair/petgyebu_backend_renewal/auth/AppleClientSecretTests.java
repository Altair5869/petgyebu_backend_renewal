package org.altair.petgyebu_backend_renewal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AppleClientSecretTests {

    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private ECKey key;

    @BeforeEach
    void setUp() throws Exception {
        key = new ECKeyGenerator(Curve.P_256).generate();
    }

    static String pem(ECKey ecKey) throws Exception {
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(ecKey.toPrivateKey().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + base64 + "\n-----END PRIVATE KEY-----\n";
    }

    @Test
    void createsEs256JwtSignedWithTheKey() throws Exception {
        AppleClientSecret secret = new AppleClientSecret("TEAM123", "com.altair.petgyebu", "KEY456", pem(key), CLOCK);

        SignedJWT jwt = SignedJWT.parse(secret.create());

        assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.ES256);
        assertThat(jwt.getHeader().getKeyID()).isEqualTo("KEY456");
        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        assertThat(claims.getIssuer()).isEqualTo("TEAM123");
        assertThat(claims.getSubject()).isEqualTo("com.altair.petgyebu");
        assertThat(claims.getAudience()).isEqualTo(List.of("https://appleid.apple.com"));
        assertThat(claims.getIssueTime().toInstant()).isEqualTo(NOW);
        assertThat(claims.getExpirationTime().getTime() - claims.getIssueTime().getTime()).isEqualTo(300_000L);
        assertThat(jwt.verify(new ECDSAVerifier(key.toPublicJWK()))).isTrue();
    }

    @Test
    void configuredOnlyWhenAllFourValuesArePresent() throws Exception {
        String pem = pem(key);

        assertThat(new AppleClientSecret("T", "C", "K", pem, CLOCK).configured()).isTrue();
        assertThat(new AppleClientSecret("", "C", "K", pem, CLOCK).configured()).isFalse();
        assertThat(new AppleClientSecret("T", "", "K", pem, CLOCK).configured()).isFalse();
        assertThat(new AppleClientSecret("T", "C", "", pem, CLOCK).configured()).isFalse();
        assertThat(new AppleClientSecret("T", "C", "K", "", CLOCK).configured()).isFalse();
    }

    @Test
    void nonP256KeyFailsAtStartupWithoutLeakingKeyContent() throws Exception {
        String p384 = pem(new ECKeyGenerator(Curve.P_384).generate());

        assertThatThrownBy(() -> new AppleClientSecret("T", "C", "K", p384, CLOCK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasNoCause();
    }

    @Test
    void unparsableKeyFailsWithoutLeakingKeyContent() {
        String garbage = "-----BEGIN PRIVATE KEY-----\nTOP-SECRET-KEY-MATERIAL\n-----END PRIVATE KEY-----";

        assertThatThrownBy(() -> new AppleClientSecret("T", "C", "K", garbage, CLOCK))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("TOP-SECRET-KEY-MATERIAL"));
    }
}
