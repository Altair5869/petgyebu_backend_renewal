package org.altair.petgyebu_backend_renewal.search;

import java.util.Collection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

// 메모 검색 색인 동기화(실험). elasticsearch 엔진일 때만 동작한다. 지출 쓰기와 같은 트랜잭션에서 search_outbox에 행을 남기면
// 별도 작업이 ES에 반영한다. 꺼져 있으면(postgres 엔진) 아무것도 하지 않는다.
@Component
public class SearchSync {

    private static final Logger log = LoggerFactory.getLogger(SearchSync.class);

    private final boolean enabled;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<ExpenseIndex> index;

    public SearchSync(@Value("${petgyebu.search.engine:postgres}") String engine, JdbcTemplate jdbc,
            ObjectProvider<ExpenseIndex> index) {
        this.enabled = "elasticsearch".equals(engine);
        this.jdbc = jdbc;
        this.index = index;
    }

    // 반드시 지출을 바꾸는 트랜잭션 안에서 부른다. 롤백되면 기록도 함께 사라진다.
    public void recordChanged(Collection<Long> expenseIds) {
        if (!enabled || expenseIds.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("INSERT INTO search_outbox (expense_id) VALUES (?)", expenseIds.stream()
                .map(id -> new Object[] {id}).toList());
    }

    // 탈퇴 커밋 뒤 그 사용자의 색인 문서를 바로 지우는 빠른 경로다. 탈퇴 트랜잭션이 지출마다 outbox 행을 남기므로
    // 여기서 실패해도 다음 작업자 주기에 문서가 지워진다. 실패는 로그만 남기고 삼킨다.
    public void userWithdrawn(long userId) {
        if (!enabled) {
            return;
        }
        try {
            index.getObject().deleteUser(userId);
        } catch (Exception e) {
            log.warn("search index user delete failed: {}", e.getClass().getSimpleName());
        }
    }
}
