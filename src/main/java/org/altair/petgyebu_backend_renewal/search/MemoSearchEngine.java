package org.altair.petgyebu_backend_renewal.search;

import java.util.List;
import org.altair.petgyebu_backend_renewal.expense.Expense;

public interface MemoSearchEngine {

    // after는 첫 페이지면 null이다. items는 최대 limit개다.
    Result search(long userId, MemoSearchQuery query, SearchCursor after, int limit);

    record Result(List<Expense> items, long totalCount, long totalAmount) {
    }
}
