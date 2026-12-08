package org.altair.petgyebu_backend_renewal.expense;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

// 지출 묶음 삭제 본문. 오류 경로는 ids 또는 ids[i] 형식이다.
record ExpenseBatchDeleteRequest(
        @NotNull(message = "지출 ID 목록이 필요합니다.") @Size(min = 1, max = 100, message = "1건 이상 100건 이하여야 합니다.") List<@NotNull(message = "지출 ID가 필요합니다.") @Positive(message = "1 이상이어야 합니다.") Long> ids) {
}
