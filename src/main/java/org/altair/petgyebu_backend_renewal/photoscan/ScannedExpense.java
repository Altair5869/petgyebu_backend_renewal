package org.altair.petgyebu_backend_renewal.photoscan;

// 모델이 사진에서 읽어 준 원본 한 건. Claude structured output 스키마로도 쓰이므로 스키마는 null을 허용하지 않아 모델은 모르는 값을 ""(문자열)·0(amount)·false(refund)로 준다. 그래도 필드는 null로 역직렬화될 수 있다.
// date는 "YYYY-MM-DD", 연도가 없으면 "MM-DD", 못 읽으면 "" 또는 null. refund는 취소·환불·입금이면 true.
public record ScannedExpense(Long amount, String date, String merchant, String category, Boolean refund) {
}
