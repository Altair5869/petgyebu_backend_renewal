package org.altair.petgyebu_backend_renewal.search;

import java.util.List;
import org.altair.petgyebu_backend_renewal.auth.AuthUser;
import org.altair.petgyebu_backend_renewal.expense.ExpenseController.ExpenseResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class MemoSearchController {

    record MemoSearchResponse(List<ExpenseResponse> items, String nextCursor, long totalCount, long totalAmount) {
    }

    private final MemoSearchService service;

    public MemoSearchController(MemoSearchService service) {
        this.service = service;
    }

    @GetMapping("/expenses/search")
    MemoSearchResponse search(@AuthenticationPrincipal AuthUser authUser,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        MemoSearchService.Page page = service.search(authUser.userId(), q, limit, cursor);
        return new MemoSearchResponse(page.items().stream().map(ExpenseResponse::of).toList(), page.nextCursor(),
                page.totalCount(), page.totalAmount());
    }
}
