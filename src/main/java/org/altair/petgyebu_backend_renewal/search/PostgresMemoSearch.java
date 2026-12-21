package org.altair.petgyebu_backend_renewal.search;

import java.util.List;
import org.altair.petgyebu_backend_renewal.expense.Expense;
import org.altair.petgyebu_backend_renewal.expense.ExpenseRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "petgyebu.search.engine", havingValue = "postgres", matchIfMissing = true)
public class PostgresMemoSearch implements MemoSearchEngine {

    private final ExpenseRepository expenses;

    public PostgresMemoSearch(ExpenseRepository expenses) {
        this.expenses = expenses;
    }

    @Override
    public Result search(long userId, MemoSearchQuery query, SearchCursor after, int limit) {
        String pattern = query.likePattern();
        List<Expense> items = after == null
                ? expenses.findMemoMatches(userId, pattern, limit)
                : expenses.findMemoMatchesAfter(userId, pattern, after.expenseDate(), after.id(), limit);
        ExpenseRepository.MemoTotals totals = expenses.memoMatchTotals(userId, pattern);
        return new Result(items, totals.count(), totals.amount());
    }
}
