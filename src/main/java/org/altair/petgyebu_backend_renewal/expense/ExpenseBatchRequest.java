package org.altair.petgyebu_backend_renewal.expense;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

// 지출 묶음 생성 본문. 항목 검증은 ExpenseRequest와 같고, 오류 경로는 expenses[i].amount 형식이다.
record ExpenseBatchRequest(
        @NotNull(message = "지출 목록이 필요합니다.") @Size(min = 1, max = 20, message = "1건 이상 20건 이하여야 합니다.") List<@NotNull(message = "지출 항목이 필요합니다.") @Valid ExpenseRequest> expenses) {
}
