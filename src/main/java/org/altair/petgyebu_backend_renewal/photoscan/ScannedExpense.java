package org.altair.petgyebu_backend_renewal.photoscan;

// 모델이 사진에서 읽어 준 원본 한 건. Claude structured output 스키마로도 쓰이므로 모든 필드가 null일 수 있다.
// date는 "YYYY-MM-DD", 연도가 없으면 "MM-DD", 못 읽으면 null. refund는 취소·환불·입금이면 true.
public record ScannedExpense(Long amount, String date, String merchant, String category, Boolean refund) {
}
