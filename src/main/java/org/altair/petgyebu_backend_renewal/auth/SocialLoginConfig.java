package org.altair.petgyebu_backend_renewal.auth;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.pem.PemContent;
import org.springframework.boot.ssl.pem.PemSslStoreBundle;
import org.springframework.boot.ssl.pem.PemSslStoreDetails;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SocialLoginProperties.class)
public class SocialLoginConfig {
    private static final Logger log = LoggerFactory.getLogger(SocialLoginConfig.class);


    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    static final String APPLE_ISSUER = "https://appleid.apple.com";

    @Bean
    JwksIdTokenVerifier appleIdTokenVerifier(SocialLoginProperties properties, Clock clock) {
        SocialLoginProperties.Apple apple = properties.apple();
        // Apple 네이티브 로그인 토큰의 aud는 번들 ID(= client-id)다. 비어 있으면 503이다.
        List<String> clientIds = apple.clientId().isEmpty() ? List.of() : List.of(apple.clientId());
        return new JwksIdTokenVerifier("Apple", apple.jwkSetUri(), Set.of(APPLE_ISSUER), clientIds, clock,
                CONNECT_TIMEOUT, READ_TIMEOUT);
    }

    // 탈퇴 시 Apple 토큰 철회. 키 설정(team/key id·private key)이 비어 있으면 철회는 503이다.
    @Bean
    AppleAccountRevoker appleAccountRevoker(SocialLoginProperties properties, Clock clock,
            JwksIdTokenVerifier appleIdTokenVerifier) {
        SocialLoginProperties.Apple apple = properties.apple();
        AppleClientSecret secret = new AppleClientSecret(apple.teamId(), apple.clientId(), apple.keyId(),
                apple.privateKey(), clock);
        return new AppleTokenRevoker(apple.baseUrl(), apple.clientId(), secret, appleIdTokenVerifier,
                CONNECT_TIMEOUT, READ_TIMEOUT);
    }

    @Bean
    SocialIdentityVerifier socialIdentityVerifier(SocialLoginProperties properties, Clock clock,
            JwksIdTokenVerifier appleIdTokenVerifier) {
        return new ProviderSocialIdentityVerifier(
                new KakaoTokenVerifier(properties.kakao().baseUrl(), properties.kakao().appId(),
                        CONNECT_TIMEOUT, READ_TIMEOUT),
                new JwksIdTokenVerifier("Google", properties.google().jwkSetUri(),
                        Set.of("accounts.google.com", "https://accounts.google.com"), properties.google().clientIds(),
                        clock, CONNECT_TIMEOUT, READ_TIMEOUT),
                appleIdTokenVerifier, new DemoCredentialVerifier(properties.demo().password()),
                new TossAnonKeyVerifier(properties.toss().baseUrl(), tossRequestFactory(properties.toss())));
    }

    // 인라인 PEM 인증서·개인 키로 mTLS 요청 팩터리를 만든다. 설정이 없으면 null(503), PEM이 잘못되면 예외로 기동을 멈춘다.
    static ClientHttpRequestFactory tossRequestFactory(SocialLoginProperties.Toss toss) {
        if (!toss.configured()) {
            if (!toss.certificate().isEmpty() || !toss.privateKey().isEmpty()) {
                log.warn("Toss mTLS is partially configured; TOSS login stays unavailable");
            }
            return null;
        }
        // PEM 헤더·푸터가 없는 값은 Spring이 파일 경로로 읽으려 하고 예외 메시지에 값을 그대로 담으므로 먼저 막는다.
        if (!PemContent.isPresentInText(toss.certificate()) || !PemContent.isPresentInText(toss.privateKey())) {
            throw new IllegalStateException("Invalid Toss mTLS certificate or private key PEM");
        }
        SSLSocketFactory socketFactory;
        try {
            SslBundle bundle = SslBundle.of(new PemSslStoreBundle(
                    PemSslStoreDetails.forCertificate(toss.certificate()).withPrivateKey(toss.privateKey()), null));
            socketFactory = bundle.createSslContext().getSocketFactory();
        } catch (RuntimeException e) {
            // cause 체인에도 비밀값이 남을 수 있어 cause 없이 다시 던진다.
            throw new IllegalStateException("Invalid Toss mTLS certificate or private key PEM");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws IOException {
                if (connection instanceof HttpsURLConnection https) {
                    https.setSSLSocketFactory(socketFactory);
                }
                super.prepareConnection(connection, httpMethod);
            }
        };
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }
}
