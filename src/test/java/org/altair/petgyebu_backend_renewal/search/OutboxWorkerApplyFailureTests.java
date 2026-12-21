package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.jayway.jsonpath.JsonPath;
import org.altair.petgyebu_backend_renewal.support.MutableClock;
import org.altair.petgyebu_backend_renewal.support.NoriElasticsearch;
import org.altair.petgyebu_backend_renewal.support.TestAuthConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 살아 있는 ES에서 apply가 실패하는 경로(인덱스가 사라진 경우). 인덱스 상태를 바꾸므로 전용 컨테이너를 쓴다.
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "petgyebu.search.outbox.poll-interval=1h"})
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class OutboxWorkerApplyFailureTests {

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
    @Autowired ElasticsearchClient client;

    @Test
    void failedApplyRollsBackLeavesRowsPendingAndLogsNoMemo(CapturedOutput out) throws Exception {
        jdbc.execute("TRUNCATE search_outbox, photo_scan_usage, expenses, category_goals, monthly_budgets, users "
                + "RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
        worker.drainOnce(); // 인덱스를 만든다.
        client.indices().delete(d -> d.index("expenses_v1").ignoreUnavailable(true));
        String body = mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:a\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.accessToken");
        mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000,\"expenseDate\":\"2026-10-13\",\"memo\":\"비밀메모내용\"}"))
                .andExpect(status().isCreated());
        int before = out.getAll().length();

        assertThatThrownBy(worker::drainOnce).isInstanceOf(IllegalStateException.class);
        worker.tick();

        String after = out.getAll().substring(before);
        assertThat(after).contains("search outbox apply failed: 1 rows, IllegalStateException")
                .doesNotContain("비밀메모내용");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_outbox WHERE processed_at IS NULL", Long.class))
                .isEqualTo(1);
    }
}
