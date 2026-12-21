package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 기본(postgres) 엔진에서는 지출을 써도 search_outbox가 늘지 않는다.
@Testcontainers
@SpringBootTest(properties = "petgyebu.search.engine=postgres")
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class SearchOutboxPostgresModeTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationContext context;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE search_outbox, photo_scan_usage, expenses, category_goals, monthly_budgets, users RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
    }

    @Test
    void postgresModeRecordsNothing() throws Exception {
        String login = mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:a\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(login, "$.accessToken");

        mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000,\"expenseDate\":\"2026-10-13\",\"memo\":\"m\"}"))
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_outbox", Integer.class)).isZero();
    }

    @Test
    void postgresModeCreatesNoElasticsearchBeans() {
        assertThat(context.getBeanNamesForType(OutboxWorker.class)).isEmpty();
        assertThat(context.getBeanNamesForType(ExpenseIndex.class)).isEmpty();
        assertThat(context.getBeanNamesForType(Reindexer.class)).isEmpty();
    }
}
