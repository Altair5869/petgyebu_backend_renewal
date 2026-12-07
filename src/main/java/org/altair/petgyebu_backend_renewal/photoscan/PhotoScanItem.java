package org.altair.petgyebu_backend_renewal.photoscan;

import java.time.LocalDate;
import org.altair.petgyebu_backend_renewal.expense.Category;

// 지출 규칙에 맞게 정리한 응답 항목. category와 merchant는 알 수 없으면 null이다.
// dateEstimated는 사진에 연도가 없어 추론했거나 날짜를 못 읽어 오늘로 채웠다는 뜻이다(앱이 확인 안내를 띄운다).
public record PhotoScanItem(long amount, LocalDate expenseDate, boolean dateEstimated, Category category,
        String merchant) {
}
