package org.altair.petgyebu_backend_renewal.common;

import java.io.IOException;

// 길이를 모르는 요청 본문이 요청 본문 한도를 넘었을 때 읽기 도중 던진다. ApiExceptionHandler가 필드 없는 400 INVALID_REQUEST로 바꾼다.
public class RequestBodyTooLargeException extends IOException {

    public RequestBodyTooLargeException() {
        super("요청 본문이 너무 큽니다.");
    }
}
