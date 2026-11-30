package org.altair.petgyebu_backend_renewal.support;

import java.util.concurrent.atomic.AtomicInteger;
import org.altair.petgyebu_backend_renewal.auth.AppleAccountRevoker;
import org.altair.petgyebu_backend_renewal.common.ApiException;

// 테스트와 bootTestRun 공용 가짜 철회기. 코드 "ok:<sub>"에서 <sub>가 기대값과 같을 때만 성공한다.
public class FakeAppleAccountRevoker implements AppleAccountRevoker {

    private final AtomicInteger calls = new AtomicInteger();

    @Override
    public void revoke(String authorizationCode, String expectedSub) {
        calls.incrementAndGet();
        if (authorizationCode.equals("unavailable")) {
            throw ApiException.socialLoginUnavailable();
        }
        if (authorizationCode.equals("ok:" + expectedSub)) {
            return;
        }
        throw ApiException.appleReauthFailed();
    }

    public int calls() {
        return calls.get();
    }

    public void reset() {
        calls.set(0);
    }
}
