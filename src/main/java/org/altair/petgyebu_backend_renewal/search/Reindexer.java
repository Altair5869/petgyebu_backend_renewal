package org.altair.petgyebu_backend_renewal.search;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.altair.petgyebu_backend_renewal.expense.Expense;
import org.altair.petgyebu_backend_renewal.expense.ExpenseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

// 새 버전 인덱스에 전부 다시 넣고 별칭을 옮긴다(실험). 전체가 작업자 잠금을 쥔 한 트랜잭션이라 작업자가 옛 인덱스에 쓰거나 재생과 겹치지 않는다.
// shortcut: 기준 시각 T는 트랜잭션 시작 시각이다. T 이전에 시작해 bulk 읽기 뒤 커밋한 쓰기는 읽기와 재생에서 빠지지만, 그 outbox 행은 대기로 남아
// 재색인 커밋 뒤(그동안 작업자는 잠금에 막힌다) 작업자가 새 별칭에 반영한다. 유실은 없고 반영만 늦다, 그 지연이 문제면 쓰기를 멈추고 돌린다.
@Component
@ConditionalOnProperty(name = "petgyebu.search.engine", havingValue = "elasticsearch")
public class Reindexer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(Reindexer.class);
    private static final int BATCH = 1000;

    public record ReindexResult(String index, long indexed, int replayed) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ExpenseRepository expenses;
    private final ExpenseIndex index;
    private final boolean onStart;

    public Reindexer(JdbcTemplate jdbc, TransactionTemplate tx, ExpenseRepository expenses, ExpenseIndex index,
            @Value("${petgyebu.search.reindex-on-start:false}") boolean onStart) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.expenses = expenses;
        this.index = index;
        this.onStart = onStart;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (onStart) {
            ReindexResult r = reindex();
            log.info("search reindex done: index={}, indexed={}, replayed={}", r.index(), r.indexed(), r.replayed());
        }
    }

    public ReindexResult reindex() {
        return reindex(() -> {
        });
    }

    ReindexResult reindex(Runnable afterBulkLoad) {
        try {
            List<String> old = index.indicesBehindAlias();
            ReindexResult result = tx.execute(status -> {
                jdbc.execute("SELECT pg_advisory_xact_lock(" + OutboxWorker.WORKER_LOCK + ")");
                return load(old, afterBulkLoad);
            });
            for (String name : old) {
                index.deleteIndex(name);
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ReindexResult load(List<String> old, Runnable afterBulkLoad) {
        OffsetDateTime t = jdbc.queryForObject("SELECT now()", OffsetDateTime.class);
        int version = old.stream().mapToInt(n -> Integer.parseInt(n.substring(n.lastIndexOf('v') + 1))).max()
                .orElse(0) + 1;
        String name = null;
        boolean moved = false;
        try {
            name = index.createVersionedIndex(version);
            long indexed = 0;
            long afterId = 0;
            List<Expense> rows;
            while (!(rows = expenses.findWithMemoAfterId(afterId, BATCH)).isEmpty()) {
                index.bulkIndex(name, rows);
                indexed += rows.size();
                afterId = rows.get(rows.size() - 1).id();
            }
            afterBulkLoad.run();
            index.moveAlias(name);
            moved = true;
            Set<Long> ids = new LinkedHashSet<>(jdbc.queryForList(
                    "SELECT DISTINCT expense_id FROM search_outbox WHERE created_at >= ?", Long.class, t));
            if (!ids.isEmpty()) {
                List<Expense> upserts = expenses.findAllById(ids);
                upserts.forEach(e -> ids.remove(e.id()));
                index.apply(upserts, ids);
                ids.addAll(upserts.stream().map(Expense::id).toList());
            }
            return new ReindexResult(name, indexed, ids.size());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (!moved && name != null) {
                try {
                    index.deleteIndex(name); // 실패한 재시도가 같은 이름과 부딪히지 않게 한다.
                } catch (IOException | RuntimeException ignored) {
                    // 원래 예외를 가리지 않는다.
                }
            }
        }
    }
}
