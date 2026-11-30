package org.altair.petgyebu_backend_renewal.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.time.Duration;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

// 인가 코드를 Apple 토큰으로 바꿔 그 사용자의 것인지 확인한 뒤 refresh token을 철회한다.
// 코드·토큰·client secret은 로그와 예외 메시지에 남기지 않는다. 로그는 상태 코드와 예외 클래스 이름만 쓴다.
class AppleTokenRevoker implements AppleAccountRevoker {

    private static final Logger log = LoggerFactory.getLogger(AppleTokenRevoker.class);

    private record TokenResponse(@JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("id_token") String idToken) {
    }

    private record ErrorResponse(String error) {
    }

    private final RestClient client;
    private final String clientId;
    private final AppleClientSecret secret;
    private final JwksIdTokenVerifier appleVerifier;

    AppleTokenRevoker(URI baseUrl, String clientId, AppleClientSecret secret, JwksIdTokenVerifier appleVerifier,
            Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        this.client = RestClient.builder().baseUrl(baseUrl.toString()).requestFactory(requestFactory).build();
        this.clientId = clientId;
        this.secret = secret;
        this.appleVerifier = appleVerifier;
    }

    @Override
    public void revoke(String authorizationCode, String expectedSub) {
        if (!secret.configured()) {
            log.warn("Apple client secret is not configured");
            throw ApiException.socialLoginUnavailable();
        }
        String clientSecret = secret.create();
        TokenResponse tokens = exchange(authorizationCode, clientSecret);
        String sub;
        try {
            sub = appleVerifier.verify(tokens.idToken());
        } catch (ApiException e) {
            // 서명·발급자·대상·만료 검증 실패(401)는 재인증 실패다. JWKS 장애(503)는 그대로 둔다.
            if (e.status() == HttpStatus.UNAUTHORIZED) {
                throw ApiException.appleReauthFailed();
            }
            throw e;
        }
        if (!sub.equals(expectedSub)) {
            log.warn("Apple reauthorization belongs to another account");
            throw ApiException.appleReauthFailed();
        }
        revokeRefreshToken(tokens.refreshToken(), clientSecret);
    }

    private TokenResponse exchange(String authorizationCode, String clientSecret) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("code", authorizationCode);
        form.add("grant_type", "authorization_code");
        TokenResponse tokens;
        try {
            tokens = client.post()
                    .uri("/auth/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200) {
                            return response.bodyTo(TokenResponse.class);
                        }
                        if (status == 400 && isInvalidGrant(response)) {
                            log.warn("Apple rejected authorization code: status=400 error=invalid_grant");
                            throw ApiException.appleReauthFailed();
                        }
                        log.warn("Apple token exchange failed: status={}", status);
                        throw ApiException.socialLoginUnavailable();
                    });
        } catch (RestClientException e) {
            log.warn("Apple token exchange unavailable: {}", e.getClass().getSimpleName());
            throw ApiException.socialLoginUnavailable();
        }
        if (tokens == null || isBlank(tokens.refreshToken()) || isBlank(tokens.idToken())) {
            log.warn("Apple token response missing refresh_token or id_token");
            throw ApiException.socialLoginUnavailable();
        }
        return tokens;
    }

    private static boolean isInvalidGrant(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            ErrorResponse error = response.bodyTo(ErrorResponse.class);
            return error != null && "invalid_grant".equals(error.error());
        } catch (RestClientException e) {
            return false;
        }
    }

    private void revokeRefreshToken(String refreshToken, String clientSecret) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("token", refreshToken);
        form.add("token_type_hint", "refresh_token");
        try {
            client.post()
                    .uri("/auth/revoke")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status != 200) {
                            log.warn("Apple token revoke failed: status={}", status);
                            throw ApiException.socialLoginUnavailable();
                        }
                        return null;
                    });
        } catch (RestClientException e) {
            log.warn("Apple token revoke unavailable: {}", e.getClass().getSimpleName());
            throw ApiException.socialLoginUnavailable();
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
