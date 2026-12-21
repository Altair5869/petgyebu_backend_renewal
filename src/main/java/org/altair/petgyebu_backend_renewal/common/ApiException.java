package org.altair.petgyebu_backend_renewal.common;

import java.util.List;
import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final List<ApiError.FieldError> fields;

    public ApiException(HttpStatus status, String code, String message, List<ApiError.FieldError> fields) {
        super(message);
        this.status = status;
        this.code = code;
        this.fields = fields;
    }

    public static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.", null);
    }

    public static ApiException socialLoginFailed() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "SOCIAL_LOGIN_FAILED", "소셜 로그인을 확인할 수 없습니다.", null);
    }

    public static ApiException socialLoginUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SOCIAL_LOGIN_UNAVAILABLE",
                "소셜 로그인을 사용할 수 없습니다.", null);
    }

    // 탈퇴 전 Apple 재인증 코드가 만료·재사용되었거나 다른 Apple 계정의 것이다.
    public static ApiException appleReauthFailed() {
        return new ApiException(HttpStatus.BAD_REQUEST, "APPLE_REAUTH_FAILED", "Apple 재인증을 확인할 수 없습니다.", null);
    }

    public static ApiException invalidRequest(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "요청 값이 올바르지 않습니다.",
                List.of(new ApiError.FieldError(field, message)));
    }

    // 다른 사용자의 지출과 없는 지출을 구분하지 않는다.
    public static ApiException expenseNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "EXPENSE_NOT_FOUND", "지출을 찾을 수 없습니다.", null);
    }

    public static ApiException invalidCursor() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "커서가 올바르지 않습니다.", null);
    }

    // 홈 진입 조건. 둘 다 없으면 펫을 먼저 안내한다.
    public static ApiException petRequired() {
        return new ApiException(HttpStatus.CONFLICT, "PET_REQUIRED", "펫을 먼저 선택해야 합니다.", null);
    }

    public static ApiException budgetRequired() {
        return new ApiException(HttpStatus.CONFLICT, "BUDGET_REQUIRED", "현재 월 예산을 먼저 설정해야 합니다.", null);
    }

    // 카테고리 목표를 저장할 그 달 예산이 없다. 코드는 BUDGET_REQUIRED로 같다.
    public static ApiException monthBudgetRequired() {
        return new ApiException(HttpStatus.CONFLICT, "BUDGET_REQUIRED", "이 달 예산을 먼저 설정해야 합니다.", null);
    }

    public static ApiException categoryGoalsExceedBudget() {
        return new ApiException(HttpStatus.CONFLICT, "CATEGORY_GOALS_EXCEED_BUDGET",
                "카테고리 목표 합계가 월 예산을 넘을 수 없습니다.", null);
    }

    public static ApiException idempotencyKeyReused() {
        return new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                "같은 Idempotency-Key로 다른 내용의 지출이 이미 저장되었습니다.", null);
    }

    public static ApiException monthlyExpenseLimitExceeded() {
        return new ApiException(HttpStatus.CONFLICT, "MONTHLY_EXPENSE_LIMIT_EXCEEDED",
                "한 달에 기록할 수 있는 지출은 최대 1,000건입니다.", null);
    }

    // 사진 인식 하루 한도(서울 날짜 기준)를 넘었다.
    public static ApiException photoScanLimitExceeded() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "PHOTO_SCAN_LIMIT_EXCEEDED",
                "오늘은 사진 입력을 더 쓸 수 없습니다.", null);
    }

    // 키 없음, 시간 초과, Anthropic 오류 등 사진을 읽지 못했다.
    public static ApiException photoScanUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PHOTO_SCAN_UNAVAILABLE",
                "지금은 사진을 읽을 수 없습니다.", null);
    }

    // 검색 엔진(Elasticsearch)을 쓸 수 없다. 지출 쓰기에는 영향이 없다.
    public static ApiException searchUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SEARCH_UNAVAILABLE", "검색을 잠시 사용할 수 없습니다.", null);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<ApiError.FieldError> fields() {
        return fields;
    }
}
