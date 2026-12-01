package org.altair.petgyebu_backend_renewal.auth;

import java.net.URI;
import java.util.Map;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

// 앱인토스 미니앱의 인가 코드를 anonKey로 교환한다. mTLS 인증서가 필요하며, 코드는 한 번만 쓸 수 있다.
// 비즈니스 오류도 HTTP 200 본문(resultType=FAIL)으로 오므로 본문의 오류 코드로 판정한다.
class TossAnonKeyVerifier {

    private static final Logger log = LoggerFactory.getLogger(TossAnonKeyVerifier.class);

    static final String EXCHANGE_PATH = "/api-partner/v1/apps-in-toss/users/anon-key/exchange";
    private static final String INVALID_CODE = "4011";

    private record Success(String anonKey) {
    }

    private record ExchangeError(String errorCode) {
    }

    private record ExchangeResponse(String resultType, Success success, ExchangeError error) {
    }

    private final RestClient client;

    // requestFactory가 null이면 mTLS 인증서가 설정되지 않은 것이다.
    TossAnonKeyVerifier(URI baseUrl, ClientHttpRequestFactory requestFactory) {
        this.client = requestFactory == null ? null
                : RestClient.builder().baseUrl(baseUrl.toString()).requestFactory(requestFactory).build();
    }

    String verify(String code) {
        if (client == null) {
            throw ApiException.socialLoginUnavailable();
        }
        if (code.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.socialLoginFailed();
        }
        ExchangeResponse response;
        try {
            response = client.post()
                    .uri(EXCHANGE_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("code", code))
                    .retrieve()
                    .body(ExchangeResponse.class);
        } catch (RestClientException e) {
            log.warn("Toss anon key exchange unavailable: {}", e.getClass().getSimpleName());
            throw ApiException.socialLoginUnavailable();
        }
        if (response == null) {
            log.warn("Toss anon key exchange returned an empty response");
            throw ApiException.socialLoginUnavailable();
        }
        if ("SUCCESS".equals(response.resultType())) {
            if (response.success() == null || response.success().anonKey() == null
                    || response.success().anonKey().isBlank()) {
                log.warn("Toss anon key exchange succeeded without an anonKey");
                throw ApiException.socialLoginUnavailable();
            }
            return response.success().anonKey();
        }
        String errorCode = response.error() == null ? null : response.error().errorCode();
        if (INVALID_CODE.equals(errorCode)) {
            log.warn("Toss rejected auth code: errorCode={}", errorCode);
            throw ApiException.socialLoginFailed();
        }
        log.warn("Toss anon key exchange failed: resultType={} errorCode={}", sanitize(response.resultType()),
                sanitize(errorCode));
        throw ApiException.socialLoginUnavailable();
    }

    // 외부 응답 값이 로그 줄을 깨지 않도록 짧게 자르고 제어 문자를 뺀다.
    private static String sanitize(String value) {
        if (value == null) {
            return "none";
        }
        String clean = value.replaceAll("\\p{Cntrl}", "");
        return clean.length() > 32 ? clean.substring(0, 32) : clean;
    }
}
