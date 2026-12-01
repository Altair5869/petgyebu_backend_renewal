package org.altair.petgyebu_backend_renewal.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SocialLoginProperties.class)
public class SocialLoginConfig {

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
                appleIdTokenVerifier, new DemoCredentialVerifier(properties.demo().password()));
    }
}
