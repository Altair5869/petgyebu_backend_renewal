package org.altair.petgyebu_backend_renewal.auth;

// 탈퇴할 때 앱이 새로 받은 Apple 인가 코드로 그 사용자의 Apple 토큰을 철회한다.
// 실패하면 ApiException.appleReauthFailed()(400) 또는 ApiException.socialLoginUnavailable()(503)을 던진다.
public interface AppleAccountRevoker {

    void revoke(String authorizationCode, String expectedSub);
}
