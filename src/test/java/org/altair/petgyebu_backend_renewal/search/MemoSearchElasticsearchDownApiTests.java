package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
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

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "spring.elasticsearch.uris=http://127.0.0.1:1"})
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class MemoSearchElasticsearchDownApiTests {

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
    void searchIs503WhenElasticsearchIsDown() throws Exception {
        String a = accessToken();

        mvc.perform(get("/api/v1/expenses/search").param("q", "사료").header("Authorization", "Bearer " + a))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SEARCH_UNAVAILABLE"));
    }

    @Test
    void expenseWritesStillSucceed() throws Exception {
        String a = accessToken();
        String body = mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000,\"expenseDate\":\"2026-10-02\",\"category\":\"FOOD\",\"memo\":\"사료\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(body, "$.id");

        mvc.perform(patch("/api/v1/expenses/" + id).header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"memo\":\"간식\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/expenses/" + id).header("Authorization", "Bearer " + a))
                .andExpect(status().isNoContent());
    }

    @Test
    void failureLogDoesNotContainQuery(CapturedOutput out) throws Exception {
        String a = accessToken();

        mvc.perform(get("/api/v1/expenses/search").param("q", "비밀메모검색어").header("Authorization", "Bearer " + a))
                .andExpect(status().isServiceUnavailable());

        assertThat(out.getAll()).doesNotContain("비밀메모검색어");
    }

    private String accessToken() throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"credential\":\"ok:a\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}
