package org.altair.petgyebu_backend_renewal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(OutputCaptureExtension.class)
class DemoCredentialVerifierTests {

    private static final String PASSWORD = "correct-horse-battery-staple-1";

    @Test
    void matchingPasswordReturnsReviewer() {
        assertThat(new DemoCredentialVerifier(PASSWORD).verify(PASSWORD)).isEqualTo("reviewer");
    }

    @Test
    void wrongPasswordIsSocialLoginFailed() {
        DemoCredentialVerifier verifier = new DemoCredentialVerifier(PASSWORD);

        assertThatThrownBy(() -> verifier.verify("wrong")).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(e.code()).isEqualTo("SOCIAL_LOGIN_FAILED");
        });
        assertThatThrownBy(() -> verifier.verify(null)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo("SOCIAL_LOGIN_FAILED"));
    }

    @Test
    void emptyPasswordIsUnavailable() {
        DemoCredentialVerifier verifier = new DemoCredentialVerifier("");

        assertThatThrownBy(() -> verifier.verify("")).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.code()).isEqualTo("SOCIAL_LOGIN_UNAVAILABLE");
        });
    }

    @Test
    void shortPasswordFailsAtConstruction() {
        String shortPassword = "a".repeat(DemoCredentialVerifier.MIN_PASSWORD_LENGTH - 1);

        assertThatThrownBy(() -> new DemoCredentialVerifier(shortPassword))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(shortPassword);
    }

    @Test
    void twentyFourCharsIsAccepted() {
        String password = "a".repeat(24);

        assertThat(new DemoCredentialVerifier(password).verify(password)).isEqualTo("reviewer");
    }

    @Test
    void wrongPasswordWarningDoesNotLogInput(CapturedOutput output) {
        DemoCredentialVerifier verifier = new DemoCredentialVerifier(PASSWORD);
        String input = "attempted-secret-input-xyz";

        assertThatThrownBy(() -> verifier.verify(input)).isInstanceOf(ApiException.class);

        assertThat(output.getAll()).contains("WARN").doesNotContain(input).doesNotContain(PASSWORD);
    }
}
