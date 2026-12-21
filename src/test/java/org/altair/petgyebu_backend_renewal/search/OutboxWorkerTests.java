package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.jayway.jsonpath.JsonPath;
import org.altair.petgyebu_backend_renewal.support.MutableClock;
import org.altair.petgyebu_backend_renewal.support.NoriElasticsearch;
import org.altair.petgyebu_backend_renewal.support.TestAuthConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "petgyebu.search.outbox.poll-interval=1h"})
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class OutboxWorkerTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Container
    @ServiceConnection
    static ElasticsearchContainer es = NoriElasticsearch.container();

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxWorker worker;
    @Autowired ExpenseIndex index;
    @Autowired ElasticsearchClient client;

    @BeforeEach
    void reset() throws Exception {
        jdbc.execute("TRUNCATE search_outbox, photo_scan_usage, expenses, category_goals, monthly_budgets, users "
                + "RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
        index.ensureIndex();
        client.deleteByQuery(d -> d.index(ExpenseIndex.ALIAS).query(q -> q.matchAll(m -> m)).refresh(true));
    }

    @Test
    void createdMemoBecomesSearchable() throws Exception {
        String a = accessToken("a");
        create(a, "고양이 사료");
        sync();
        assertThat(count(a, "사료")).isEqualTo(1);
    }

    @Test
    void editedMemoReplacesOldText() throws Exception {
        String a = accessToken("a");
        long id = create(a, "사료");
        sync();
        patchMemo(a, id, "\"간식\"");
        sync();
        assertThat(count(a, "사료")).isZero();
        assertThat(count(a, "간식")).isEqualTo(1);
    }

    @Test
    void clearedMemoRemovesDocument() throws Exception {
        String a = accessToken("a");
        long id = create(a, "사료");
        sync();
        patchMemo(a, id, "null");
        sync();
        assertThat(count(a, "사료")).isZero();
    }

    @Test
    void whitespaceMemoRemovesDocument() throws Exception {
        String a = accessToken("a");
        long id = create(a, "사료");
        sync();
        patchMemo(a, id, "\"   \"");
        sync();
        assertThat(count(a, "사료")).isZero();
    }

    @Test
    void deletedAndBatchDeletedExpensesDisappear() throws Exception {
        String a = accessToken("a");
        long one = create(a, "사료 하나");
        long two = create(a, "사료 둘");
        long three = create(a, "사료 셋");
        sync();
        assertThat(count(a, "사료")).isEqualTo(3);

        mvc.perform(delete("/api/v1/expenses/" + one).header("Authorization", "Bearer " + a))
                .andExpect(status().isNoContent());
        sync();
        assertThat(count(a, "사료")).isEqualTo(2);

        mvc.perform(post("/api/v1/expenses/batch-delete").header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[" + two + "," + three + "]}"))
                .andExpect(status().isOk());
        sync();
        assertThat(count(a, "사료")).isZero();
    }

    @Test
    void processedRowsAreMarkedAndNotReapplied() throws Exception {
        String a = accessToken("a");
        create(a, "사료");
        create(a, "간식");
        assertThat(worker.drainOnce()).isEqualTo(2);
        assertThat(worker.drainOnce()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_outbox WHERE processed_at IS NOT NULL",
                Long.class)).isEqualTo(2);
    }

    @Test
    void oneTickDrainsMoreThanOneBatch() {
        jdbc.update("INSERT INTO search_outbox (expense_id) SELECT g FROM generate_series(1, ?) g",
                OutboxWorker.BATCH * 2 + 1);

        worker.tick();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_outbox WHERE processed_at IS NULL",
                Long.class)).isZero();
    }

    @Test
    void purgeDeletesOnlyRowsProcessedOverADayAgo() {
        jdbc.update("INSERT INTO search_outbox (expense_id, processed_at) VALUES (1, now() - interval '25 hours')");
        jdbc.update("INSERT INTO search_outbox (expense_id, processed_at) VALUES (2, now() - interval '1 hour')");
        jdbc.update("INSERT INTO search_outbox (expense_id) VALUES (3)");

        assertThat(worker.purgeProcessed()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT expense_id FROM search_outbox ORDER BY id", Long.class))
                .containsExactly(2L, 3L);
    }

    @Test
    void withdrawalDeletesUsersDocuments() throws Exception {
        String a = accessToken("a");
        String b = accessToken("b");
        create(a, "사료 a");
        create(b, "사료 b");
        sync();
        long userA = jdbc.queryForObject("SELECT id FROM users ORDER BY id LIMIT 1", Long.class);
        assertThat(docsOf(userA)).isEqualTo(1);

        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer " + a))
                .andExpect(status().is2xxSuccessful());
        index.refreshForTest();

        assertThat(docsOf(userA)).isZero();
        assertThat(count(b, "사료")).isEqualTo(1);
    }

    @Test
    void withdrawalRecordsOutboxRowsForAllUsersExpensesAndDrainRemovesTheirDocs() throws Exception {
        String a = accessToken("a");
        String b = accessToken("b");
        long a1 = create(a, "사료 a1");
        long a2 = create(a, "사료 a2");
        create(b, "사료 b");
        long userA = jdbc.queryForObject("SELECT id FROM users ORDER BY id LIMIT 1", Long.class);
        // 아직 색인되지 않은 채 탈퇴한다. 탈퇴가 남긴 행을 작업자가 처리하면 그 사용자의 문서가 없어야 한다.
        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer " + a))
                .andExpect(status().is2xxSuccessful());
        assertThat(jdbc.queryForList("SELECT expense_id FROM search_outbox ORDER BY id DESC LIMIT 2", Long.class))
                .containsExactlyInAnyOrder(a1, a2);

        sync();

        assertThat(docsOf(userA)).isZero();
        assertThat(count(b, "사료")).isEqualTo(1);
    }

    @Test
    void workerHoldingTheAdvisoryLockBlocksOthers() throws Exception {
        String a = accessToken("a");
        create(a, "사료");
        try (var lockHolder = jdbc.getDataSource().getConnection()) {
            lockHolder.createStatement().execute("SELECT pg_advisory_lock(7302021001)");
            try {
                assertThat(worker.drainOnce()).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM search_outbox WHERE processed_at IS NULL",
                        Long.class)).isEqualTo(1);
            } finally {
                lockHolder.createStatement().execute("SELECT pg_advisory_unlock(7302021001)");
            }
        }
        assertThat(worker.drainOnce()).isEqualTo(1);
    }

    private long docsOf(long userId) throws Exception {
        return client.count(c -> c.index(ExpenseIndex.ALIAS)
                .query(q -> q.term(t -> t.field("user_id").value(userId)))).count();
    }

    private void sync() throws Exception {
        worker.drainOnce();
        index.refreshForTest();
    }

    private int count(String token, String q) throws Exception {
        String body = mvc.perform(get("/api/v1/expenses/search").header("Authorization", "Bearer " + token)
                        .param("q", q))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.totalCount");
    }

    private long create(String token, String memo) throws Exception {
        String body = mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000,\"expenseDate\":\"2026-10-13\",\"memo\":\"" + memo + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void patchMemo(String token, long id, String memoJson) throws Exception {
        mvc.perform(patch("/api/v1/expenses/" + id).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"memo\":" + memoJson + "}"))
                .andExpect(status().isOk());
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}
