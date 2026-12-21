package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.altair.petgyebu_backend_renewal.support.MutableClock;
import org.altair.petgyebu_backend_renewal.support.TestAuthConfig;
import org.junit.jupiter.api.BeforeEach;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// ES가 연결 불가일 때 행이 대기로 남고, 로그에 메모가 없고, 탈퇴가 막히지 않는지 확인한다.
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "spring.elasticsearch.uris=http://127.0.0.1:1",
        "petgyebu.search.outbox.poll-interval=1h"})
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class OutboxWorkerElasticsearchDownTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxWorker worker;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE search_outbox, photo_scan_usage, expenses, category_goals, monthly_budgets, users "
                + "RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
    }

    @Test
    void failedApplyLeavesRowsPending() throws Exception {
        create(accessToken("a"), "사료");

        assertThatThrownBy(worker::drainOnce).isInstanceOf(RuntimeException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_outbox WHERE processed_at IS NULL", Long.class))
                .isEqualTo(1);
    }

    @Test
    void failureLogDoesNotContainMemo(CapturedOutput out) throws Exception {
        create(accessToken("a"), "비밀메모내용");

        worker.tick();

        assertThat(out.getAll()).contains("search outbox apply failed").doesNotContain("비밀메모내용");
    }

    @Test
    void withdrawalSucceedsWhileElasticsearchIsDown() throws Exception {
        String a = accessToken("a");
        create(a, "사료");

        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer " + a))
                .andExpect(status().is2xxSuccessful());
    }

    private void create(String token, String memo) throws Exception {
        mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000,\"expenseDate\":\"2026-10-13\",\"memo\":\"" + memo + "\"}"))
                .andExpect(status().isCreated());
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}
