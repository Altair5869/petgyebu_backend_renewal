package org.altair.petgyebu_backend_renewal.auth;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

// Apple 토큰 API에 보낼 client secret(ES256 JWT)을 요청마다 만든다. 개인키는 Apple에서 받은 .p8(PKCS#8 PEM)이다.
final class AppleClientSecret {

    private static final String AUDIENCE = "https://appleid.apple.com";
    private static final Duration LIFETIME = Duration.ofMinutes(5);

    private final String teamId;
    private final String clientId;
    private final String keyId;
    private final ECPrivateKey privateKey;
    private final Clock clock;

    AppleClientSecret(String teamId, String clientId, String keyId, String privateKeyPem, Clock clock) {
        this.teamId = teamId;
        this.clientId = clientId;
        this.keyId = keyId;
        this.privateKey = privateKeyPem.isEmpty() ? null : parse(privateKeyPem);
        this.clock = clock;
    }

    boolean configured() {
        return !teamId.isEmpty() && !clientId.isEmpty() && !keyId.isEmpty() && privateKey != null;
    }

    String create() {
        if (!configured()) {
            throw new IllegalStateException("Apple client secret is not configured");
        }
        Instant now = clock.instant();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(teamId)
                .subject(clientId)
                .audience(AUDIENCE)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(LIFETIME)))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keyId).build(), claims);
        try {
            jwt.sign(new ECDSASigner(privateKey));
        } catch (JOSEException e) {
            // 원인 메시지에 키 정보가 섞이지 않게 클래스 이름만 남긴다.
            throw new IllegalStateException("Apple client secret signing failed: " + e.getClass().getSimpleName());
        }
        return jwt.serialize();
    }

    // 파싱 실패 메시지와 원인에 키 내용이 들어가지 않게 원인 예외를 붙이지 않는다.
    private static ECPrivateKey parse(String pem) {
        String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            ECPrivateKey key = (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der));
            // ES256은 P-256 키만 서명할 수 있다. 다른 곡선은 탈퇴 때 500이 되므로 시작 시점에 거부한다.
            if (!Curve.P_256.equals(Curve.forECParameterSpec(key.getParams()))) {
                throw new IllegalArgumentException("Apple private key must be a P-256 key");
            }
            return key;
        } catch (IllegalArgumentException | GeneralSecurityException | ClassCastException e) {
            throw new IllegalArgumentException("Apple private key is not a valid PKCS#8 EC key");
        }
    }
}
