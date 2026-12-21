package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Collections;
import java.util.List;
import org.altair.petgyebu_backend_renewal.support.MutableClock;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 지출 쓰기와 같은 트랜잭션에서 search_outbox에 쓰는지 확인한다. ES는 일부러 연결 불가로 둔다.
@Testcontainers
@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "spring.elasticsearch.uris=http://127.0.0.1:1",
        "petgyebu.search.outbox.poll-interval=1h"})
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class SearchOutboxRecordingTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE search_outbox, photo_scan_usage, expenses, category_goals, monthly_budgets, users RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
    }

    @Test
    void createRecordsOne() throws Exception {
        String a = accessToken("a");
        long id = create(a, null);
        assertThat(outboxIds()).containsExactly(id);
    }

    @Test
    void idempotentReplayRecordsNothingMore() throws Exception {
        String a = accessToken("a");
        String key = "6f1c1b0e-8a53-4f43-9d7a-1f6a1c0d2e11";
        long id = create(a, key);
        send(a, "/api/v1/expenses", key, "{\"amount\":1000,\"expenseDate\":\"2026-10-13\",\"memo\":\"m\"}")
                .andExpect(status().isOk());
        assertThat(outboxIds()).containsExactly(id);
    }

    @Test
    void batchCreateRecordsEach() throws Exception {
        String a = accessToken("a");
        String body = send(a, "/api/v1/expenses/batch", null, """
                {"expenses":[{"amount":1,"expenseDate":"2026-10-01"},{"amount":2,"expenseDate":"2026-10-02"},
                             {"amount":3,"expenseDate":"2026-10-03"}]}
                """).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        List<Integer> ids = JsonPath.read(body, "$.expenses[*].id");
        assertThat(outboxIds()).containsExactlyElementsOf(ids.stream().map(Integer::longValue).toList());
        assertThat(outboxIds()).hasSize(3);
    }

    @Test
    void updateRecordsAndMissingUpdateRecordsNothing() throws Exception {
        String a = accessToken("a");
        long id = create(a, null);
        mvc.perform(patch("/api/v1/expenses/" + id).header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"memo\":\"new\"}"))
                .andExpect(status().isOk());
        assertThat(outboxIds()).containsExactly(id, id);

        mvc.perform(patch("/api/v1/expenses/99999").header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"memo\":\"new\"}"))
                .andExpect(status().isNotFound());
        assertThat(outboxIds()).containsExactly(id, id);
    }

    @Test
    void deleteRecordsAndMissingDeleteRecordsNothing() throws Exception {
        String a = accessToken("a");
        long id = create(a, null);
        mvc.perform(delete("/api/v1/expenses/" + id).header("Authorization", "Bearer " + a))
                .andExpect(status().isNoContent());
        assertThat(outboxIds()).containsExactly(id, id);

        mvc.perform(delete("/api/v1/expenses/" + id).header("Authorization", "Bearer " + a))
                .andExpect(status().isNotFound());
        assertThat(outboxIds()).containsExactly(id, id);
    }

    @Test
    void batchDeleteRecordsOnlyActuallyDeletedOwnIds() throws Exception {
        String a = accessToken("a");
        String b = accessToken("b");
        long a1 = create(a, null);
        long a2 = create(a, null);
        long b1 = create(b, null);
        jdbc.execute("TRUNCATE search_outbox");

        send(a, "/api/v1/expenses/batch-delete", null,
                "{\"ids\":[" + a1 + "," + a2 + "," + b1 + ",999]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.deletedCount").value(2));

        assertThat(outboxIds()).containsExactlyInAnyOrder(a1, a2);
    }

    @Test
    void monthlyLimitRejectionRecordsNothing() throws Exception {
        String a = accessToken("a");
        jdbc.batchUpdate("INSERT INTO expenses (user_id, amount, expense_date, category) VALUES (1, 1000, '2026-10-01', 'FOOD')",
                Collections.nCopies(1000, new Object[] {}));
        send(a, "/api/v1/expenses", null, "{\"amount\":1000,\"expenseDate\":\"2026-10-13\"}")
                .andExpect(status().isConflict());
        assertThat(outboxIds()).isEmpty();
    }

    private long create(String token, String key) throws Exception {
        String body = send(token, "/api/v1/expenses", key, "{\"amount\":1000,\"expenseDate\":\"2026-10-13\",\"memo\":\"m\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private ResultActions send(String token, String path, String key, String json) throws Exception {
        var req = post(path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json);
        if (key != null) {
            req = req.header("Idempotency-Key", key);
        }
        return mvc.perform(req);
    }

    private List<Long> outboxIds() {
        return jdbc.queryForList("SELECT expense_id FROM search_outbox ORDER BY id", Long.class);
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}
