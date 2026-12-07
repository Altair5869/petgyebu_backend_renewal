package org.altair.petgyebu_backend_renewal.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import org.altair.petgyebu_backend_renewal.photoscan.PhotoReader;
import org.altair.petgyebu_backend_renewal.support.TestAuthConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 실제 HTTP로 길이를 모르는(chunked) 본문을 보내 필터 → 예외 변환 경로 전체를 확인한다.
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestAuthConfig.class)
class RequestBodyLimitHttpTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Value("${local.server.port}") int port;
    @MockitoBean PhotoReader reader;

    @Test
    void chunkedBodyOverLimitIs400WithoutReachingTheReader() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        String login = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login/kakao"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString("{\"credential\":\"ok:chunk\"}")).build(), BodyHandlers.ofString()).body();
        String token = JsonPath.read(login, "$.accessToken");
        byte[] body = ("{\"image\":\"" + "A".repeat(8_388_700) + "\",\"mediaType\":\"image/jpeg\"}")
                .getBytes(StandardCharsets.UTF_8);

        // 입력 스트림 게시자는 길이를 알리지 않아 Transfer-Encoding: chunked로 전송된다.
        var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/expenses/photo-scan"))
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                .POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build(), BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST").contains("요청 본문이 너무 큽니다.");
        verifyNoInteractions(reader);
    }
}
