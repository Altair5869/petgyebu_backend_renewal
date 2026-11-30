package org.altair.petgyebu_backend_renewal.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// 스토어 심사용 데모 로그인: 공유 비밀번호가 일치하면 고정 사용자 ID를 돌려준다. 비밀번호는 로그·예외에 남기지 않는다.
final class DemoCredentialVerifier {

    static final String DEMO_USER_ID = "reviewer";
    static final int MIN_PASSWORD_LENGTH = 24;

    private static final Logger log = LoggerFactory.getLogger(DemoCredentialVerifier.class);

    private final byte[] password;

    // 빈 값이면 데모 로그인은 꺼진다(503). 너무 짧은 값은 추측하기 쉬우므로 기동을 막는다.
    DemoCredentialVerifier(String password) {
        String value = password == null ? "" : password;
        if (!value.isEmpty() && value.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException(
                    "petgyebu.social.demo.password는 비우거나 " + MIN_PASSWORD_LENGTH + "자 이상이어야 합니다.");
        }
        this.password = value.getBytes(StandardCharsets.UTF_8);
    }

    String verify(String credential) {
        if (password.length == 0) {
            throw ApiException.socialLoginUnavailable();
        }
        byte[] input = (credential == null ? "" : credential).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(password, input)) {
            log.warn("데모 로그인 비밀번호가 일치하지 않습니다.");
            throw ApiException.socialLoginFailed();
        }
        return DEMO_USER_ID;
    }

    @Override
    public String toString() {
        return "DemoCredentialVerifier";
    }
}
