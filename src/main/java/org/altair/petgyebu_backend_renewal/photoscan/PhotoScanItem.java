package org.altair.petgyebu_backend_renewal.photoscan;

import java.time.LocalDate;
import org.altair.petgyebu_backend_renewal.expense.Category;

// 지출 규칙에 맞게 정리한 응답 항목. category와 merchant는 알 수 없으면 null이다.
public record PhotoScanItem(long amount, LocalDate expenseDate, Category category, String merchant) {
}
