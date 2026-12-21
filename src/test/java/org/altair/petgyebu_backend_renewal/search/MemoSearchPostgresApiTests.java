package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class MemoSearchPostgresApiTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE photo_scan_usage, expenses, category_goals, monthly_budgets, users, search_outbox "
                + "RESTART IDENTITY");
    }

    @Test
    void findsOwnMemosNewestFirstWithTotals() throws Exception {
        String a = accessToken("a");
        accessToken("b");
        seed(1, "2026-10-02", 30000, "고양이사료값");
        seed(1, "2026-10-05", 20000, "사료");
        seed(1, "2026-10-03", 5000, "간식");
        seed(2, "2026-10-04", 9000, "사료");

        search(a, "q", "사료")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].expenseDate").value("2026-10-05"))
                .andExpect(jsonPath("$.items[1].expenseDate").value("2026-10-02"))
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.totalAmount").value(50000))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void neverReturnsOtherUsersExpenses() throws Exception {
        String a = accessToken("a");
        accessToken("b");
        seed(2, "2026-10-04", 9000, "사료");

        search(a, "q", "사료")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalCount").value(0))
                .andExpect(jsonPath("$.totalAmount").value(0));
    }

    @Test
    void pagesWithoutGapsOrDuplicates() throws Exception {
        String a = accessToken("a");
        for (int i = 0; i < 25; i++) {
            seed(1, "2026-10-" + String.format("%02d", 1 + i % 10), 1000, "사료 " + i);
        }
        Set<Integer> ids = new HashSet<>();
        String cursor = null;
        List<Integer> sizes = new java.util.ArrayList<>();
        do {
            String body = (cursor == null ? search(a, "q", "사료", "limit", "10")
                    : search(a, "q", "사료", "limit", "10", "cursor", cursor))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalCount").value(25))
                    .andReturn().getResponse().getContentAsString();
            List<Integer> page = JsonPath.read(body, "$.items[*].id");
            sizes.add(page.size());
            assertThat(ids.addAll(page)).isTrue();
            cursor = JsonPath.read(body, "$.nextCursor");
        } while (cursor != null);

        assertThat(sizes).containsExactly(10, 10, 5);
        assertThat(ids).hasSize(25);
    }

    @Test
    void rejectsCursorFromOtherUserOrOtherQuery() throws Exception {
        String a = accessToken("a");
        String b = accessToken("b");
        for (int i = 0; i < 3; i++) {
            seed(1, "2026-10-0" + (i + 1), 1000, "사료");
            seed(2, "2026-10-0" + (i + 1), 1000, "사료");
        }
        String cursor = JsonPath.read(
                search(a, "q", "사료", "limit", "1").andReturn().getResponse().getContentAsString(), "$.nextCursor");

        search(b, "q", "사료", "limit", "1", "cursor", cursor)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CURSOR"));
        search(a, "q", "간식", "limit", "1", "cursor", cursor)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CURSOR"));
    }

    @Test
    void validatesQAndLimit() throws Exception {
        String a = accessToken("a");

        invalid(search(a), "q");
        invalid(search(a, "q", "   "), "q");
        invalid(search(a, "q", "가".repeat(51)), "q");
        invalid(search(a, "q", "a", "limit", "0"), "limit");
        invalid(search(a, "q", "a", "limit", "51"), "limit");
    }

    @Test
    void treatsLikeWildcardsLiterally() throws Exception {
        String a = accessToken("a");
        seed(1, "2026-10-02", 1000, "50% 할인");
        seed(1, "2026-10-03", 5000, "5000원");

        search(a, "q", "50%").andExpect(jsonPath("$.totalCount").value(1));
        search(a, "q", "_").andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void treatsSpecialCharactersLiterally() throws Exception {
        String a = accessToken("a");
        seed(1, "2026-10-02", 1000, "C:\\사료");
        seed(1, "2026-10-03", 2000, "\"간식\"");
        seed(1, "2026-10-04", 3000, "병원(정기)");
        seed(1, "2026-10-05", 4000, "*표시");
        seed(1, "2026-10-06", 5000, "평범한 메모");

        for (String q : new String[] {"\\", "\"간식\"", "(", "*"}) {
            search(a, "q", q)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.totalCount").value(1));
        }
    }

    @Test
    void searchPathDoesNotCollideWithExpenseById() throws Exception {
        String a = accessToken("a");

        search(a, "q", "a").andExpect(status().isOk());
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/expenses/search?q=a")).andExpect(status().isUnauthorized());
    }

    private static void invalid(ResultActions r, String field) throws Exception {
        r.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value(field));
    }

    // kv는 이름, 값 순서의 쌍이다. 값을 인코딩 없이 그대로 넘긴다.
    private ResultActions search(String token, String... kv) throws Exception {
        var req = get("/api/v1/expenses/search").header("Authorization", "Bearer " + token);
        for (int i = 0; i < kv.length; i += 2) {
            req = req.param(kv[i], kv[i + 1]);
        }
        return mvc.perform(req);
    }

    private void seed(long userId, String date, long amount, String memo) {
        jdbc.update("INSERT INTO expenses (user_id, amount, expense_date, category, memo) "
                + "VALUES (?, ?, ?::date, 'FOOD', ?)", userId, amount, date, memo);
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}
