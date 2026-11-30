package org.altair.petgyebu_backend_renewal.user;

// Apple 사용자 탈퇴 때만 쓰이는 재인증 코드. 다른 제공자는 본문을 보내도 무시된다.
public record WithdrawRequest(String appleAuthorizationCode) {
}
