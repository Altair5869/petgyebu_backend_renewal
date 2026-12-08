package org.altair.petgyebu_backend_renewal.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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

// POST /expenses/batch-delete 계약. TestAuthConfig.START = 서울 2026-10-13 09:00
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class ExpenseBatchDeleteApiTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE photo_scan_usage, expenses, category_goals, monthly_budgets, users RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
    }

    @Test
    void deletesSelectedAndKeepsTheRest() throws Exception {
        String a = accessToken("a");
        long id1 = createExpense(a, 1000);
        long id2 = createExpense(a, 2000);
        long id3 = createExpense(a, 3000);

        delete(a, ids(id1, id2)).andExpect(status().isOk()).andExpect(jsonPath("$.deletedCount").value(2));

        assertThat(remainingIds()).containsExactly(id3);
    }

    @Test
    void skipsOtherUsersExpensesWithoutCountingThem() throws Exception {
        String a = accessToken("a");
        String b = accessToken("b");
        long mine = createExpense(a, 1000);
        long theirs = createExpense(b, 2000);

        delete(a, ids(mine, theirs)).andExpect(status().isOk()).andExpect(jsonPath("$.deletedCount").value(1));

        assertThat(remainingIds()).containsExactly(theirs);
    }

    @Test
    void missingAndDuplicateIdsAreCountedOnce() throws Exception {
        String a = accessToken("a");
        long id1 = createExpense(a, 1000);

        delete(a, ids(id1, id1, 99999L)).andExpect(status().isOk())
                .andExpect(jsonPath("$.deletedCount").value(1));
        delete(a, ids(id1)).andExpect(status().isOk()).andExpect(jsonPath("$.deletedCount").value(0));
    }

    @Test
    void sizeBoundaries() throws Exception {
        String a = accessToken("a");

        delete(a, "{\"ids\":[]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("ids"));
        delete(a, ids(range(101))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("ids"));
        delete(a, ids(range(100))).andExpect(status().isOk()).andExpect(jsonPath("$.deletedCount").value(0));
    }

    @Test
    void nonPositiveIdIsIndexedFieldError() throws Exception {
        String a = accessToken("a");

        delete(a, ids(1L, 0L)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("ids[1]"));
        delete(a, ids(-1L)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("ids[0]"));
    }

    @Test
    void nullItemAndMissingIdsAreFieldErrors() throws Exception {
        String a = accessToken("a");

        delete(a, "{\"ids\":[null]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("ids[0]"));
        delete(a, "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("ids"));
        delete(a, "{\"ids\":[\"x\"]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void nonIntegerAndOverflowingIdsAreRejectedWithoutDeleting() throws Exception {
        String a = accessToken("a");
        long id1 = createExpense(a, 1000);

        delete(a, "{\"ids\":[1.5]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("ids"));
        delete(a, "{\"ids\":[99999999999999999999]}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("ids"));

        assertThat(remainingIds()).containsExactly(id1);
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(post("/api/v1/expenses/batch-delete").contentType(MediaType.APPLICATION_JSON)
                        .content(ids(1L)))
                .andExpect(status().isUnauthorized());
    }

    private static Long[] range(int n) {
        return IntStream.rangeClosed(1, n).mapToObj(Long::valueOf).toArray(Long[]::new);
    }

    private static String ids(Long... ids) {
        List<Long> list = new ArrayList<>(List.of(ids));
        return "{\"ids\":[" + list.stream().map(String::valueOf).collect(Collectors.joining(",")) + "]}";
    }

    private List<Long> remainingIds() {
        return jdbc.queryForList("SELECT id FROM expenses ORDER BY id", Long.class);
    }

    private long createExpense(String token, long amount) throws Exception {
        String body = mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":" + amount + ",\"expenseDate\":\"2026-10-13\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private ResultActions delete(String token, String json) throws Exception {
        return mvc.perform(post("/api/v1/expenses/batch-delete").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }
}
