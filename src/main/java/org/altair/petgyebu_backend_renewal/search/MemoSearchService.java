package org.altair.petgyebu_backend_renewal.search;

import java.util.List;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.altair.petgyebu_backend_renewal.expense.Expense;
import org.springframework.stereotype.Service;

@Service
public class MemoSearchService {

    static final int MAX_LIMIT = 50;

    public record Page(List<Expense> items, String nextCursor, long totalCount, long totalAmount) {
    }

    private final MemoSearchEngine engine;

    public MemoSearchService(MemoSearchEngine engine) {
        this.engine = engine;
    }

    public Page search(long userId, String q, int limit, String cursor) {
        MemoSearchQuery query = MemoSearchQuery.parse(q);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw ApiException.invalidRequest("limit", "1 이상 " + MAX_LIMIT + " 이하만 허용합니다.");
        }
        SearchCursor after = cursor == null ? null : SearchCursor.decode(cursor, userId, query);
        // 한 건 더 읽어 다음 페이지가 실제로 있는지 확인한다.
        MemoSearchEngine.Result result = engine.search(userId, query, after, limit + 1);
        if (result.items().size() <= limit) {
            return new Page(result.items(), null, result.totalCount(), result.totalAmount());
        }
        List<Expense> items = result.items().subList(0, limit);
        Expense last = items.getLast();
        String next = new SearchCursor(userId, SearchCursor.hash(query), last.expenseDate(), last.id()).encode();
        return new Page(items, next, result.totalCount(), result.totalAmount());
    }
}
