package org.altair.petgyebu_backend_renewal.auth;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

// 카카오 앱 ID와 구글·애플 클라이언트 ID는 공개 값이다. 애플 private key만 비밀값이다. 비어 있으면 해당 공급자 로그인은 503이다.
@ConfigurationProperties("petgyebu.social")
public record SocialLoginProperties(@DefaultValue Kakao kakao, @DefaultValue Google google,
        @DefaultValue Apple apple, @DefaultValue Demo demo, @DefaultValue Toss toss) {

    public record Kakao(String appId, @DefaultValue("https://kapi.kakao.com") URI baseUrl) {

        public Kakao {
            appId = appId == null ? "" : appId.strip();
        }
    }

    public record Google(List<String> clientIds,
            @DefaultValue("https://www.googleapis.com/oauth2/v3/certs") URI jwkSetUri) {

        public Google {
            clientIds = clientIds == null ? List.of()
                    : clientIds.stream().map(String::strip).filter(id -> !id.isEmpty()).toList();
        }
    }

    // clientId는 앱 번들 ID로 ID 토큰의 aud이자 토큰 교환의 client_id다. teamId·keyId·privateKey는 client secret(ES256 JWT) 서명용이다.
    public record Apple(String clientId,
            @DefaultValue("https://appleid.apple.com/auth/keys") URI jwkSetUri,
            @DefaultValue("https://appleid.apple.com") URI baseUrl,
            String teamId, String keyId, String privateKey) {

        public Apple {
            clientId = clientId == null ? "" : clientId.strip();
            teamId = teamId == null ? "" : teamId.strip();
            keyId = keyId == null ? "" : keyId.strip();
            privateKey = privateKey == null ? "" : privateKey.strip();
        }

        // 기본 toString은 privateKey를 그대로 출력하므로 로그에 새지 않게 뺀다.
        @Override
        public String toString() {
            return "Apple[clientId=" + clientId + ", jwkSetUri=" + jwkSetUri + ", baseUrl=" + baseUrl
                    + ", teamId=" + teamId + ", keyId=" + keyId + "]";
        }
    }

    // 스토어 심사용 데모 로그인 비밀번호(비밀값). 비어 있으면 데모 로그인은 503이다.
    public record Demo(String password) {

        public Demo {
            password = password == null ? "" : password.strip();
        }

        // 기본 toString은 password를 그대로 출력하므로 로그에 새지 않게 뺀다.
        @Override
        public String toString() {
            return "Demo[]";
        }
    }

    // 앱인토스 파트너 API mTLS 클라이언트 인증서(PEM)와 개인 키(비밀값). 둘 다 있어야 TOSS 로그인이 동작하고, 아니면 503이다.
    public record Toss(String certificate, String privateKey,
            @DefaultValue("https://apps-in-toss-api.toss.im") URI baseUrl) {

        public Toss {
            certificate = certificate == null ? "" : certificate.strip();
            privateKey = privateKey == null ? "" : privateKey.strip();
        }

        public boolean configured() {
            return !certificate.isEmpty() && !privateKey.isEmpty();
        }

        // 기본 toString은 인증서와 개인 키를 그대로 출력하므로 로그에 새지 않게 뺀다.
        @Override
        public String toString() {
            return "Toss[baseUrl=" + baseUrl + "]";
        }
    }
}
