package org.altair.petgyebu_backend_renewal.expense;

import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.altair.petgyebu_backend_renewal.auth.AuthUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ExpenseController {

    public record ExpenseResponse(long id, long amount, LocalDate expenseDate, Category category, String memo) {

        public static ExpenseResponse of(Expense e) {
            return new ExpenseResponse(e.id(), e.amount(), e.expenseDate(), e.category(), e.memo());
        }
    }

    record ExpenseBatchResponse(List<ExpenseResponse> expenses) {
    }

    record ExpenseBatchDeleteResponse(int deletedCount) {
    }

    record ExpensePageResponse(List<ExpenseResponse> items, String nextCursor) {
    }

    private final ExpenseService expenseService;

    public ExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    // Idempotency-Key가 있고 같은 요청이 이미 저장됐으면 200과 기존 지출, 새로 만들면 201이다.
    @PostMapping("/expenses")
    ResponseEntity<ExpenseResponse> create(@AuthenticationPrincipal AuthUser authUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ExpenseRequest request) {
        ExpenseService.CreateResult result = expenseService.create(authUser.userId(), request, idempotencyKey);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ExpenseResponse.of(result.expense()));
    }

    // 여러 건을 전부 저장하거나 한 건도 저장하지 않는다. 같은 키의 같은 재요청은 200과 기존 목록, 새로 만들면 201이다.
    @PostMapping("/expenses/batch")
    ResponseEntity<ExpenseBatchResponse> createBatch(@AuthenticationPrincipal AuthUser authUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ExpenseBatchRequest request) {
        ExpenseService.BatchResult result = expenseService.createAll(authUser.userId(), request.expenses(),
                idempotencyKey);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new ExpenseBatchResponse(result.expenses().stream().map(ExpenseResponse::of).toList()));
    }

    @GetMapping("/months/{month}/expenses")
    ExpensePageResponse list(@AuthenticationPrincipal AuthUser authUser, @PathVariable String month,
            @RequestParam(defaultValue = "" + ExpenseService.DEFAULT_LIMIT) int limit,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) String category,
            @RequestParam(required = false) String date) {
        ExpenseService.Page page = expenseService.list(authUser.userId(), month, limit, cursor, category, date);
        return new ExpensePageResponse(page.items().stream().map(ExpenseResponse::of).toList(), page.nextCursor());
    }

    @GetMapping("/expenses/{expenseId}")
    ExpenseResponse get(@AuthenticationPrincipal AuthUser authUser, @PathVariable long expenseId) {
        return ExpenseResponse.of(expenseService.get(authUser.userId(), expenseId));
    }

    @PatchMapping("/expenses/{expenseId}")
    ExpenseResponse update(@AuthenticationPrincipal AuthUser authUser, @PathVariable long expenseId,
            @Valid @RequestBody ExpensePatch patch) {
        return ExpenseResponse.of(expenseService.update(authUser.userId(), expenseId, patch));
    }

    @DeleteMapping("/expenses/{expenseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal AuthUser authUser, @PathVariable long expenseId) {
        expenseService.delete(authUser.userId(), expenseId);
    }

    // 선택한 지출을 한 번에 지운다. 없는 ID와 다른 사용자의 ID는 건너뛰고 404를 내지 않는다.
    @PostMapping("/expenses/batch-delete")
    ExpenseBatchDeleteResponse deleteBatch(@AuthenticationPrincipal AuthUser authUser,
            @Valid @RequestBody ExpenseBatchDeleteRequest request) {
        return new ExpenseBatchDeleteResponse(expenseService.deleteAll(authUser.userId(), request.ids()));
    }
}
