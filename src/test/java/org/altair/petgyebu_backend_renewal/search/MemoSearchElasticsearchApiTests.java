package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.altair.petgyebu_backend_renewal.expense.Category;
import org.altair.petgyebu_backend_renewal.expense.Expense;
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
@SpringBootTest(properties = "petgyebu.search.engine=elasticsearch")
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class MemoSearchElasticsearchApiTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Container
    @ServiceConnection
    static ElasticsearchContainer es = NoriElasticsearch.container();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ExpenseIndex index;
    @Autowired ElasticsearchClient client;

    private long nextId;

    @BeforeEach
    void reset() throws Exception {
        jdbc.execute("TRUNCATE photo_scan_usage, expenses, category_goals, monthly_budgets, users, search_outbox "
                + "RESTART IDENTITY");
        index.ensureIndex();
        client.deleteByQuery(d -> d.index(ExpenseIndex.ALIAS).query(q -> q.matchAll(m -> m)).refresh(true));
        nextId = 1;
    }

    @Test
    void noriFindsWordInsideCompoundAndInflection() throws Exception {
        String a = accessToken("a");
        index(1, "2026-10-02", 30000, "고양이사료값");
        index(1, "2026-10-03", 20000, "사료를 샀다");
        index(1, "2026-10-04", 5000, "간식");

        search(a, "q", "사료")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].memo").value("사료를 샀다"))
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.totalAmount").value(50000));
    }

    @Test
    void andOperatorRequiresAllTerms() throws Exception {
        String a = accessToken("a");
        index(1, "2026-10-02", 1000, "고양이 사료");
        index(1, "2026-10-03", 1000, "강아지 사료");

        search(a, "q", "고양이 사료")
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalCount").value(1));
    }

    // 측정용으로 분석기를 손대지 않은 nori의 특성을 고정한다(R11). _analyze 결과: "병원비" 단독은 [병, 원비],
    // "병원비 결제"는 [병원, 비, 결제], "병원비 냈다"는 [병원, 비, ...]. 질의는 +memo:병 +memo:원비라 문서 토큰과 겹치지 않는다.
    @Test
    void noriSegmentsStandaloneWordDifferentlySoItMissesLongerMemos() throws Exception {
        String a = accessToken("a");
        index(1, "2026-10-02", 1000, "병원비 결제");
        index(1, "2026-10-03", 2000, "병원비 냈다");

        search(a, "q", "병원비")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void neverReturnsOtherUsersExpenses() throws Exception {
        String a = accessToken("a");
        accessToken("b");
        index(2, "2026-10-04", 9000, "사료");

        search(a, "q", "사료")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalCount").value(0))
                .andExpect(jsonPath("$.totalAmount").value(0));
    }

    @Test
    void pagesAndTotalsLikePostgres() throws Exception {
        String a = accessToken("a");
        for (int i = 0; i < 25; i++) {
            index(1, "2026-10-" + String.format("%02d", 1 + i % 10), 1000, "사료 " + i);
        }
        Set<Integer> ids = new HashSet<>();
        List<Integer> sizes = new ArrayList<>();
        String cursor = null;
        do {
            String body = (cursor == null ? search(a, "q", "사료", "limit", "10")
                    : search(a, "q", "사료", "limit", "10", "cursor", cursor))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalCount").value(25))
                    .andExpect(jsonPath("$.totalAmount").value(25000))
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
    void specialCharactersAreNotQuerySyntax() throws Exception {
        String a = accessToken("a");
        index(1, "2026-10-02", 1000, "사료");
        index(1, "2026-10-03", 2000, "간식");

        search(a, "q", "사료 OR 간식").andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(0));
        search(a, "q", "*").andExpect(status().isOk());
        search(a, "q", "\"(").andExpect(status().isOk());
    }

    @Test
    void queryWithNoTokensReturnsEmpty() throws Exception {
        String a = accessToken("a");
        index(1, "2026-10-02", 1000, "사료");

        for (String q : new String[] {"을", "!!!"}) {
            search(a, "q", q)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(0))
                    .andExpect(jsonPath("$.totalCount").value(0))
                    .andExpect(jsonPath("$.totalAmount").value(0));
        }
    }

    @Test
    void blankMemoIsDeletedNotIndexed() throws Exception {
        index(1, "2026-10-02", 1000, "사료");
        assertThat(client.exists(e -> e.index(ExpenseIndex.ALIAS).id("1")).value()).isTrue();

        index.apply(List.of(expense(1, "2026-10-02", 1000, "   ")), List.of());
        index.refreshForTest();

        assertThat(client.exists(e -> e.index(ExpenseIndex.ALIAS).id("1")).value()).isFalse();
    }

    @Test
    void deleteOfNeverIndexedIdAndEmptyApplySucceed() throws Exception {
        index.apply(List.of(), List.of(999L));
        index.apply(List.of(), List.of());
    }

    @Test
    void failedBulkItemThrows() {
        Expense e = expense(1, "2026-10-02", 1000, "사료");

        assertThatThrownBy(() -> index.bulkIndex("Invalid_Index", List.of(e)))
                .isInstanceOf(IllegalStateException.class);
    }

    private void index(long userId, String date, long amount, String memo) throws Exception {
        index.apply(List.of(expense(userId, date, amount, memo)), List.of());
        index.refreshForTest();
    }

    private Expense expense(long userId, String date, long amount, String memo) {
        long id = memo.isBlank() ? 1 : nextId++;
        return new Expense(id, userId, amount, LocalDate.parse(date), Category.FOOD, memo, null, null, null);
    }

    private ResultActions search(String token, String... kv) throws Exception {
        var req = get("/api/v1/expenses/search").header("Authorization", "Bearer " + token);
        for (int i = 0; i < kv.length; i += 2) {
            req = req.param(kv[i], kv[i + 1]);
        }
        return mvc.perform(req);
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
