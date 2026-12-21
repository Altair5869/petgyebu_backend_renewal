package org.altair.petgyebu_backend_renewal.search;

import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import java.io.IOException;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "petgyebu.search.engine", havingValue = "elasticsearch")
public class ElasticsearchMemoSearch implements MemoSearchEngine {

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchMemoSearch.class);

    private final ExpenseIndex index;

    public ElasticsearchMemoSearch(ExpenseIndex index) {
        this.index = index;
    }

    @Override
    public Result search(long userId, MemoSearchQuery query, SearchCursor after, int limit) {
        try {
            return index.search(userId, query, after, limit);
        } catch (ElasticsearchException | IOException e) {
            // 예외 메시지에 검색어가 들어갈 수 있어 종류만 남기고 원인은 붙이지 않는다.
            log.warn("메모 검색 실패: {}", e.getClass().getSimpleName());
            throw ApiException.searchUnavailable();
        }
    }
}
