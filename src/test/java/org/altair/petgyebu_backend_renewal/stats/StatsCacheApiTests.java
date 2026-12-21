package org.altair.petgyebu_backend_renewal.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.altair.petgyebu_backend_renewal.support.MutableClock;
import org.altair.petgyebu_backend_renewal.support.TestAuthConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 월 통계 Redis 캐시(실험). 캐시 적중은 API를 거치지 않고 DB에 직접 넣은 행이 응답에 안 보이는 것으로 확인한다.
// TestAuthConfig.START = 서울 2026-10-13 09:00 → 현재 월 2026-10
@Testcontainers
@SpringBootTest(properties = "petgyebu.stats-cache.enabled=true")
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class StatsCacheApiTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redisTemplate;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE photo_scan_usage, expenses, category_goals, monthly_budgets, users RESTART IDENTITY");
        redisTemplate.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
        clock.set(TestAuthConfig.START);
    }

    @Test
    void secondCallIsServedFromCacheWithIdenticalBody() throws Exception {
        String a = accessToken("a");
        setBudget(1, "2026-10-01", 100000);
        seedExpense(1, "2026-10-02", 30000, "FOOD");
        seedExpense(1, "2026-10-03", 10000, "CAFE");
        String first = body(stats(a, "2026-10"));

        seedExpense(1, "2026-10-04", 5000, "FOOD"); // API를 거치지 않아 캐시가 지워지지 않는다

        assertThat(body(stats(a, "2026-10"))).isEqualTo(first);
        assertThat(redisTemplate.opsForHash().hasKey("stats:1", "2026-10")).isTrue();
        assertThat(redisTemplate.getExpire("stats:1")).isBetween(1L, 600L);
    }

    @Test
    void cachedBodyKeepsNullBudgetFieldsAndDecimalScale() throws Exception {
        String a = accessToken("a");
        seedExpense(1, "2026-10-02", 10000, "FOOD");
        String first = body(stats(a, "2026-10"));
        seedExpense(1, "2026-10-03", 5000, "CAFE"); // 캐시 값을 못 읽고 DB로 가면 본문이 달라진다

        String cached = body(stats(a, "2026-10"));

        assertThat(cached).isEqualTo(first)
                .contains("\"budgetAmount\":null")
                .contains("\"sharePercent\":100.0}");
    }

    @Test
    void cacheIsPerUser() throws Exception {
        String a = accessToken("a");
        String b = accessToken("b");
        seedExpense(1, "2026-10-02", 30000, "FOOD");
        seedExpense(2, "2026-10-02", 7000, "CAFE");
        expectTotals(stats(a, "2026-10"), 30000, 1);

        expectTotals(stats(b, "2026-10"), 7000, 1);
        expectTotals(stats(a, "2026-10"), 30000, 1);
    }

    @Test
    void invalidMonthIsRejectedAndNotCached() throws Exception {
        String a = accessToken("a");

        stats(a, "2026-11").andExpect(status().isBadRequest());
        stats(a, "2026-1").andExpect(status().isBadRequest());

        assertThat(redisTemplate.hasKey("stats:1")).isFalse();
    }

    @Test
    void createEvictsCache() throws Exception {
        String a = accessToken("a");
        expectTotals(stats(a, "2026-10"), 0, 0);

        createExpense(a, 4500, "2026-10-05", "CAFE");

        expectTotals(stats(a, "2026-10"), 4500, 1);
    }

    @Test
    void batchCreateEvictsCache() throws Exception {
        String a = accessToken("a");
        expectTotals(stats(a, "2026-10"), 0, 0);

        mvc.perform(post("/api/v1/expenses/batch").header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expenses":[{"amount":1000,"expenseDate":"2026-10-01","category":"FOOD"},
                                             {"amount":2000,"expenseDate":"2026-10-02","category":"CAFE"}]}
                                """))
                .andExpect(status().isCreated());

        expectTotals(stats(a, "2026-10"), 3000, 2);
    }

    @Test
    void patchMovingToAnotherMonthEvictsBothMonths() throws Exception {
        String a = accessToken("a");
        String id = createExpense(a, 8000, "2026-10-05", "FOOD");
        expectTotals(stats(a, "2026-10"), 8000, 1);
        expectTotals(stats(a, "2026-09"), 0, 0);

        patchExpense(a, id, "{\"expenseDate\":\"2026-09-30\"}");

        expectTotals(stats(a, "2026-10"), 0, 0);
        expectTotals(stats(a, "2026-09"), 8000, 1);
    }

    @Test
    void deleteEvictsCache() throws Exception {
        String a = accessToken("a");
        String id = createExpense(a, 8000, "2026-10-05", "FOOD");
        expectTotals(stats(a, "2026-10"), 8000, 1);

        mvc.perform(delete("/api/v1/expenses/" + id).header("Authorization", "Bearer " + a))
                .andExpect(status().isNoContent());

        expectTotals(stats(a, "2026-10"), 0, 0);
    }

    @Test
    void batchDeleteEvictsCache() throws Exception {
        String a = accessToken("a");
        String id1 = createExpense(a, 8000, "2026-10-05", "FOOD");
        String id2 = createExpense(a, 2000, "2026-09-05", "CAFE");
        expectTotals(stats(a, "2026-10"), 8000, 1);
        expectTotals(stats(a, "2026-09"), 2000, 1);

        mvc.perform(post("/api/v1/expenses/batch-delete").header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[" + id1 + "," + id2 + "]}"))
                .andExpect(status().isOk());

        expectTotals(stats(a, "2026-10"), 0, 0);
        expectTotals(stats(a, "2026-09"), 0, 0);
    }

    @Test
    void budgetPutEvictsCache() throws Exception {
        String a = accessToken("a");
        seedExpense(1, "2026-10-02", 30000, "FOOD");
        stats(a, "2026-10").andExpect(jsonPath("$.budgetAmount").doesNotExist());

        mvc.perform(put("/api/v1/months/2026-10/budget").header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":100000}"))
                .andExpect(status().isOk());

        stats(a, "2026-10")
                .andExpect(jsonPath("$.budgetAmount").value(100000))
                .andExpect(jsonPath("$.spentAmount").value(30000))
                .andExpect(jsonPath("$.usagePercent").value(30.0));
    }

    @Test
    void withdrawRemovesCachedStats() throws Exception {
        String a = accessToken("a");
        seedExpense(1, "2026-10-02", 30000, "FOOD");
        expectTotals(stats(a, "2026-10"), 30000, 1);
        assertThat(redisTemplate.hasKey("stats:1")).isTrue();

        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer " + a))
                .andExpect(status().isNoContent());

        assertThat(redisTemplate.hasKey("stats:1")).isFalse();
    }

    private void setBudget(long userId, String month, long amount) {
        jdbc.update("INSERT INTO monthly_budgets (user_id, budget_month, amount) VALUES (?, ?::date, ?)",
                userId, month, amount);
    }

    private void seedExpense(long userId, String date, long amount, String category) {
        jdbc.update("INSERT INTO expenses (user_id, amount, expense_date, category) VALUES (?, ?, ?::date, ?)",
                userId, amount, date, category);
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private ResultActions stats(String token, String month) throws Exception {
        return mvc.perform(get("/api/v1/months/" + month + "/stats").header("Authorization", "Bearer " + token));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private String createExpense(String token, long amount, String date, String category) throws Exception {
        String body = mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":" + amount + ",\"expenseDate\":\"" + date + "\",\"category\":\""
                                + category + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return String.valueOf((Integer) JsonPath.read(body, "$.id"));
    }

    private void patchExpense(String token, String id, String json) throws Exception {
        mvc.perform(patch("/api/v1/expenses/" + id).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk());
    }

    private static void expectTotals(ResultActions result, long spent, int count) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(jsonPath("$.spentAmount").value(spent))
                .andExpect(jsonPath("$.expenseCount").value(count));
    }
}
