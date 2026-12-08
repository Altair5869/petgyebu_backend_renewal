package org.altair.petgyebu_backend_renewal.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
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

// POST /expenses/batch 계약. TestAuthConfig.START = 서울 2026-10-13 09:00
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class ExpenseBatchApiTests {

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
    void createsInRequestOrderThenReplayReturns200() throws Exception {
        String a = accessToken("a");
        String key = UUID.randomUUID().toString();
        String body = body(item(1000), item(2000), item(3000));

        String first = post(a, body, key).andExpect(status().isCreated())
                .andExpect(jsonPath("$.expenses.length()").value(3))
                .andExpect(jsonPath("$.expenses[0].amount").value(1000))
                .andExpect(jsonPath("$.expenses[1].amount").value(2000))
                .andExpect(jsonPath("$.expenses[2].amount").value(3000))
                .andReturn().getResponse().getContentAsString();
        String second = post(a, body, key).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat(expenseCount()).isEqualTo(3);
    }

    @Test
    void sizeBoundaries() throws Exception {
        String a = accessToken("a");

        post(a, "{\"expenses\":[]}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("expenses"));
        post(a, body(items(21)), null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("expenses"));
        post(a, body(items(20)), null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.expenses.length()").value(20));
        assertThat(expenseCount()).isEqualTo(20);
    }

    @Test
    void itemErrorUsesIndexedFieldPathAndSavesNothing() throws Exception {
        String a = accessToken("a");

        post(a, body(item(1000), item(0)), null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("expenses[1].amount"));
        assertThat(expenseCount()).isZero();
    }

    @Test
    void missingOrNullExpensesIsFieldError() throws Exception {
        String a = accessToken("a");

        post(a, "{}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("expenses"));
        post(a, "{\"expenses\":null}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("expenses"));
    }

    @Test
    void nullItemIsFieldError() throws Exception {
        String a = accessToken("a");

        post(a, "{\"expenses\":[null]}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("expenses[0]"));
        post(a, body(item(1000), "null"), null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("expenses[1]"));
        assertThat(expenseCount()).isZero();
    }

    @Test
    void malformedIdempotencyKeyIsFieldError() throws Exception {
        String a = accessToken("a");

        post(a, body(item(1000)), "not-a-uuid").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("Idempotency-Key"));
        assertThat(expenseCount()).isZero();
    }

    @Test
    void wrongJsonTypeIsInvalidRequest() throws Exception {
        String a = accessToken("a");

        post(a, "{\"expenses\":\"x\"}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/expenses/batch")
                        .contentType(MediaType.APPLICATION_JSON).content(body(item(1000))))
                .andExpect(status().isUnauthorized());
    }

    private static String item(long amount) {
        return "{\"amount\":" + amount + ",\"expenseDate\":\"2026-10-13\"}";
    }

    private static String[] items(int n) {
        String[] out = new String[n];
        for (int i = 0; i < n; i++) {
            out[i] = item(100 + i);
        }
        return out;
    }

    private static String body(String... items) {
        return "{\"expenses\":[" + String.join(",", items) + "]}";
    }

    private int expenseCount() {
        return jdbc.queryForObject("SELECT count(*) FROM expenses", Integer.class);
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/login/kakao")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private ResultActions post(String token, String json, String key) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/expenses/batch")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }
}
