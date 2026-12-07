package org.altair.petgyebu_backend_renewal.photoscan;

// 키 없음, 시간 초과, Anthropic 오류, refusal, 파싱 실패를 모두 이 예외로 모은다. 메시지에는 사진·응답 내용을 담지 않는다.
public class PhotoReaderUnavailableException extends RuntimeException {

    public PhotoReaderUnavailableException(String message) {
        super(message);
    }
}
