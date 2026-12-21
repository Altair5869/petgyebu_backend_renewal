package org.altair.petgyebu_backend_renewal.stats;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.altair.petgyebu_backend_renewal.support.TestAuthConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 캐시를 켰지만 Redis에 연결할 수 없으면 통계 조회와 지출 쓰기가 DB만으로 정상 동작해야 한다.
// 포트 1에는 아무것도 열려 있지 않아 연결이 바로 거절된다.
@Testcontainers
@SpringBootTest(properties = {"petgyebu.stats-cache.enabled=true", "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1"})
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class StatsCacheRedisDownApiTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired MockMvc mvc;

    @Test
    void statsAndWritesFallBackToDatabaseWhenRedisIsUnreachable() throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"credential\":\"ok:a\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String a = JsonPath.read(body, "$.accessToken");

        stats(a).andExpect(status().isOk()).andExpect(jsonPath("$.spentAmount").value(0));
        mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + a)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":4500,\"expenseDate\":\"2026-10-05\",\"category\":\"CAFE\"}"))
                .andExpect(status().isCreated());

        stats(a).andExpect(status().isOk())
                .andExpect(jsonPath("$.spentAmount").value(4500))
                .andExpect(jsonPath("$.expenseCount").value(1));
    }

    private org.springframework.test.web.servlet.ResultActions stats(String token) throws Exception {
        return mvc.perform(get("/api/v1/months/2026-10/stats").header("Authorization", "Bearer " + token));
    }
}
