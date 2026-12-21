package org.altair.petgyebu_backend_renewal.search;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.altair.petgyebu_backend_renewal.expense.Expense;
import org.altair.petgyebu_backend_renewal.expense.ExpenseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

// search_outbox의 대기 행을 ES에 반영한다(실험). elasticsearch 엔진일 때만 만들어지므로 스케줄링도 그때만 켜진다.
// shortcut: apply가 한 행이라도 실패하면 배치 전체를 롤백하고 다음 주기에 다시 한다. 독이 되는 행이 있으면 큐 전체가 막힌다,
// 실패 로그가 반복되거나 대기 행이 계속 쌓이면 실패 행을 건너뛰는 재시도 횟수·격리 열을 둔다.
@Component
@EnableScheduling
@ConditionalOnProperty(name = "petgyebu.search.engine", havingValue = "elasticsearch")
public class OutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxWorker.class);
    // 클러스터 전체에서 작업자를 하나로 만든다. SKIP LOCKED만으로는 같은 지출의 서로 다른 행을 두 작업자가 나눠 잡아 옛 메모가 늦게 덮을 수 있다.
    static final long WORKER_LOCK = 7_302_021_001L;
    static final int BATCH = 100;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ExpenseRepository expenses;
    private final ExpenseIndex index;

    public OutboxWorker(JdbcTemplate jdbc, TransactionTemplate tx, ExpenseRepository expenses, ExpenseIndex index) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.expenses = expenses;
        this.index = index;
    }

    @Scheduled(fixedDelayString = "${petgyebu.search.outbox.poll-interval}",
            initialDelayString = "${petgyebu.search.outbox.poll-interval}")
    void tick() {
        try {
            // 배치가 꽉 차면 대기 행이 더 있을 수 있어 바로 이어서 처리한다. 주기마다 100행으로 처리량이 묶이지 않게 한다.
            while (drainOnce() == BATCH) {
            }
        } catch (Exception e) {
            // drainOnce가 이미 행 수와 예외 종류를 warn으로 남겼다. 다음 주기에 다시 한다.
        }
    }

    // 처리한 행 수. 실패하면 트랜잭션이 롤백되어 행은 대기 상태로 남고 예외를 그대로 던진다.
    int drainOnce() {
        int[] rows = {0};
        try {
            index.ensureIndex();
            return tx.execute(status -> {
                if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class,
                        WORKER_LOCK))) {
                    return 0; // 다른 인스턴스가 처리 중이다.
                }
                List<Long> outboxIds = new ArrayList<>();
                Set<Long> expenseIds = new LinkedHashSet<>();
                jdbc.query("SELECT id, expense_id FROM search_outbox WHERE processed_at IS NULL "
                        + "ORDER BY id LIMIT " + BATCH + " FOR UPDATE SKIP LOCKED", rs -> {
                    outboxIds.add(rs.getLong("id"));
                    expenseIds.add(rs.getLong("expense_id"));
                });
                rows[0] = outboxIds.size();
                if (outboxIds.isEmpty()) {
                    return 0;
                }
                List<Expense> upserts = new ArrayList<>();
                expenses.findAllById(expenseIds).forEach(upserts::add);
                Set<Long> deletes = new LinkedHashSet<>(expenseIds);
                upserts.forEach(e -> deletes.remove(e.id()));
                try {
                    index.apply(upserts, deletes);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                jdbc.update("UPDATE search_outbox SET processed_at = now() WHERE id = ANY (?)",
                        ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", outboxIds.toArray())));
                return outboxIds.size();
            });
        } catch (IOException e) {
            log.warn("search outbox apply failed: {} rows, {}", rows[0], e.getClass().getSimpleName());
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            Throwable kind = e instanceof UncheckedIOException && e.getCause() != null ? e.getCause() : e;
            log.warn("search outbox apply failed: {} rows, {}", rows[0], kind.getClass().getSimpleName());
            throw e;
        }
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    int purgeProcessed() {
        return jdbc.update("DELETE FROM search_outbox WHERE processed_at < now() - interval '1 day'");
    }
}
