package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.altair.petgyebu_backend_renewal.support.NoriElasticsearch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "petgyebu.search.outbox.poll-interval=1h"})
class ReindexerTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Container
    @ServiceConnection
    static ElasticsearchContainer es = NoriElasticsearch.container();

    @Autowired Reindexer reindexer;
    @Autowired OutboxWorker worker;
    @Autowired ExpenseIndex index;
    @Autowired ElasticsearchClient client;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() throws Exception {
        jdbc.execute("TRUNCATE search_outbox, photo_scan_usage, expenses, category_goals, monthly_budgets, users "
                + "RESTART IDENTITY");
        jdbc.update("INSERT INTO users (provider, provider_user_id, last_login_time) VALUES ('KAKAO', 'a', now())");
        for (String name : index.indicesBehindAlias()) {
            index.deleteIndex(name);
        }
    }

    @Test
    void reindexMakesDirectlyInsertedRowsSearchable() throws Exception {
        insert("사료", "간식", "병원");
        insert((String) null);

        Reindexer.ReindexResult r = reindexer.reindex();

        assertThat(r.index()).isEqualTo("expenses_v1");
        assertThat(r.indexed()).isEqualTo(3);
        assertThat(hits("사료")).isEqualTo(1);
        assertThat(index.indicesBehindAlias()).containsExactly("expenses_v1");
    }

    @Test
    void secondReindexMovesAliasAndDropsOld() throws Exception {
        insert("사료");
        reindexer.reindex();

        Reindexer.ReindexResult r = reindexer.reindex();

        assertThat(r.index()).isEqualTo("expenses_v2");
        assertThat(index.indicesBehindAlias()).containsExactly("expenses_v2");
        assertThat(client.indices().exists(x -> x.index("expenses_v1")).value()).isFalse();
        assertThat(hits("사료")).isEqualTo(1);
    }

    @Test
    void changesDuringReindexAreReplayed() throws Exception {
        insert("사료");

        Reindexer.ReindexResult r = reindexer.reindex(() -> {
            jdbc.update("DELETE FROM expenses");
            jdbc.update("INSERT INTO search_outbox (expense_id) SELECT 1");
        });

        assertThat(r.replayed()).isEqualTo(1);
        assertThat(hits("사료")).isZero();
    }

    @Test
    void workerCannotDrainWhileReindexHoldsTheLock() throws Exception {
        insert("사료");
        jdbc.update("INSERT INTO search_outbox (expense_id) VALUES (1)");
        reindexer.reindex(); // 별칭이 있어야 작업자의 ensureIndex가 인덱스를 만들지 않는다.
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<?> reindex = CompletableFuture.runAsync(() -> reindexer.reindex(() -> {
            held.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
        // T 이전에 시작해 bulk 읽기 뒤 커밋한 쓰기를 흉내 낸다: bulk에도 재생(created_at >= T)에도 잡히지 않는다.
        insert("간식");
        jdbc.update("INSERT INTO search_outbox (expense_id, created_at) VALUES (2, now() - interval '1 hour')");

        int drained = CompletableFuture.supplyAsync(worker::drainOnce).get(30, TimeUnit.SECONDS);
        release.countDown();
        reindex.get(30, TimeUnit.SECONDS);

        assertThat(drained).isZero();
        assertThat(hits("간식")).isZero();
        assertThat(worker.drainOnce()).isPositive();
        assertThat(hits("간식")).isEqualTo(1);
        assertThat(index.indicesBehindAlias()).containsExactly("expenses_v2");
    }

    private void insert(String... memos) {
        for (String memo : memos) {
            jdbc.update("INSERT INTO expenses (user_id, amount, expense_date, category, memo) "
                    + "VALUES (1, 1000, DATE '2026-10-13', 'FOOD', ?)", memo);
        }
    }

    private int hits(String q) throws Exception {
        index.refreshForTest();
        return client.search(s -> s.index(ExpenseIndex.ALIAS)
                .query(x -> x.match(m -> m.field("memo").query(q))), java.util.Map.class).hits().hits().size();
    }
}
