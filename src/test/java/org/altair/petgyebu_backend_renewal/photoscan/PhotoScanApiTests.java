package org.altair.petgyebu_backend_renewal.photoscan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import org.altair.petgyebu_backend_renewal.support.MutableClock;
import org.altair.petgyebu_backend_renewal.support.TestAuthConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// TestAuthConfig.START = 서울 2026-10-13. 하루 한도는 2로 낮춰 둔다.
@Testcontainers
@SpringBootTest(properties = "petgyebu.photo-scan.daily-limit=2")
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class PhotoScanApiTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    static final LocalDate TODAY = LocalDate.of(2026, 10, 13);

    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean PhotoReader reader;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE photo_scan_usage, expenses, category_goals, monthly_budgets, users RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
        Mockito.reset(reader);
    }

    @Test
    void returnsNormalizedItemsAndDropsRefunds() throws Exception {
        String token = accessToken("a");
        when(reader.read(any(), eq("image/jpeg"), eq(TODAY))).thenReturn(List.of(
                new ScannedExpense(4500L, "2026-10-12", "스타벅스", "CAFE", false),
                new ScannedExpense(3000L, "2026-10-12", "환불", "OTHER", true)));

        scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[{"amount":4500,"expenseDate":"2026-10-12","dateEstimated":false,"category":"CAFE","merchant":"스타벅스"}]}
                        """, JsonCompareMode.STRICT));
        assertThat(usage()).isEqualTo(1);
    }

    @Test
    void 연도가_없는_날짜는_추정으로_표시해_돌려준다() throws Exception {
        String token = accessToken("a");
        when(reader.read(any(), eq("image/jpeg"), eq(TODAY))).thenReturn(List.of(
                new ScannedExpense(4500L, "10-12", "스타벅스", "CAFE", false)));

        scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].expenseDate").value("2026-10-12"))
                .andExpect(jsonPath("$.items[0].dateEstimated").value(true));
    }

    @Test
    void emptyResultIsOkWithEmptyItems() throws Exception {
        String token = accessToken("a");
        when(reader.read(any(), any(), any())).thenReturn(List.of());

        scan(token, jsonBody(b64(10), "image/png")).andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[]}", JsonCompareMode.STRICT));
    }

    @Test
    void unsupportedMediaTypeIsRejectedBeforeCounting() throws Exception {
        String token = accessToken("a");

        scan(token, jsonBody(b64(10), "image/heic")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("mediaType"));
        verifyNoInteractions(reader);
        assertThat(usage()).isZero();
    }

    @Test
    void notBase64IsRejectedBeforeCounting() throws Exception {
        String token = accessToken("a");

        scan(token, jsonBody("###not-base64###", "image/jpeg")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("image"));
        verifyNoInteractions(reader);
        assertThat(usage()).isZero();
    }

    @Test
    void imageOverFiveMegabytesIsRejectedBeforeCounting() throws Exception {
        String token = accessToken("a");

        scan(token, jsonBody(b64(5_242_881), "image/jpeg")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.fields[0].field").value("image"));
        verifyNoInteractions(reader);
        assertThat(usage()).isZero();
    }

    @Test
    void bodyOverEightMegabytesIsRejectedByContentLengthBeforeReading() throws Exception {
        String token = accessToken("a");
        String body = "x".repeat(8_388_609);

        scan(token, body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(reader);
        assertThat(usage()).isZero();
    }

    @Test
    void oversizedBodyIsRejectedWhateverTheSpellingOfThePath() throws Exception {
        String token = accessToken("a");
        String body = "x".repeat(8_388_609);

        mvc.perform(post("/api/v1/expenses/photo%2Dscan").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(post("/api/v1/expenses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(reader);
        assertThat(usage()).isZero();
    }

    @Test
    void imageOfExactlyFiveMegabytesIsAccepted() throws Exception {
        String token = accessToken("a");
        when(reader.read(any(), any(), any())).thenReturn(List.of());

        scan(token, jsonBody(b64(5_242_880), "image/jpeg")).andExpect(status().isOk());
    }

    @Test
    void missingFieldsAreInvalidRequest() throws Exception {
        String token = accessToken("a");

        scan(token, "{\"mediaType\":\"image/jpeg\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("image"));
        scan(token, "{\"image\":\"" + b64(10) + "\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields[0].field").value("mediaType"));
        verifyNoInteractions(reader);
        assertThat(usage()).isZero();
    }

    @Test
    void thirdCallOverDailyLimitIs429WithoutReading() throws Exception {
        String token = accessToken("a");
        when(reader.read(any(), any(), any())).thenReturn(List.of());

        scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isOk());
        scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isOk());
        scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("PHOTO_SCAN_LIMIT_EXCEEDED"));

        verify(reader, Mockito.times(2)).read(any(), any(), any());
    }

    @Test
    void limitResetsOnNextSeoulDate() throws Exception {
        String token = accessToken("a");
        when(reader.read(any(), any(), any())).thenReturn(List.of());
        for (int i = 0; i < 2; i++) {
            scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isOk());
        }

        // 서울 자정을 넘기면 새 날짜로 센다. 액세스 토큰이 만료됐으므로 다시 로그인한다.
        clock.advance(java.time.Duration.ofHours(15));
        token = accessToken("a");
        scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isOk());
    }

    @Test
    void readerFailureIs503AndStillCounts() throws Exception {
        String token = accessToken("a");
        when(reader.read(any(), any(), any())).thenThrow(new PhotoReaderUnavailableException("down"));

        scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PHOTO_SCAN_UNAVAILABLE"));
        assertThat(usage()).isEqualTo(1);
    }

    @Test
    void withoutTokenIs401() throws Exception {
        mvc.perform(post("/api/v1/expenses/photo-scan").contentType(MediaType.APPLICATION_JSON)
                .content(jsonBody(b64(10), "image/jpeg"))).andExpect(status().isUnauthorized());
        verify(reader, never()).read(any(), any(), any());
    }

    @Test
    void userDeletedMidRequestIs401() throws Exception {
        String token = accessToken("a");
        jdbc.execute("""
                CREATE FUNCTION vanish_scan_user() RETURNS trigger AS $$
                BEGIN
                  DELETE FROM users WHERE id = NEW.user_id;
                  RETURN NEW;
                END $$ LANGUAGE plpgsql""");
        jdbc.execute("""
                CREATE TRIGGER vanish_scan_user BEFORE INSERT ON photo_scan_usage
                FOR EACH ROW EXECUTE FUNCTION vanish_scan_user()""");
        try {
            scan(token, jsonBody(b64(10), "image/jpeg")).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
            verifyNoInteractions(reader);
        } finally {
            jdbc.execute("DROP TRIGGER vanish_scan_user ON photo_scan_usage");
            jdbc.execute("DROP FUNCTION vanish_scan_user()");
        }
    }

    @Test
    void imageBytesNeverReachResponseOrLogs(CapturedOutput output) throws Exception {
        String token = accessToken("a");
        String marker = Base64.getEncoder().encodeToString("PETGYEBU-SECRET-IMAGE-MARKER-1234567890".getBytes());
        when(reader.read(any(), any(), any())).thenThrow(new PhotoReaderUnavailableException("down"));

        String ok = scan(token, jsonBody(marker, "image/jpeg")).andReturn().getResponse().getContentAsString();
        String bad = scan(token, jsonBody(marker + "###", "image/jpeg")).andReturn().getResponse()
                .getContentAsString();

        assertThat(ok).doesNotContain(marker.substring(0, 20));
        assertThat(bad).doesNotContain(marker.substring(0, 20));
        assertThat(output.getAll()).doesNotContain(marker.substring(0, 20));
    }

    private int usage() {
        Integer sum = jdbc.queryForObject("SELECT COALESCE(SUM(count), 0) FROM photo_scan_usage", Integer.class);
        return sum == null ? 0 : sum;
    }

    private static String b64(int bytes) {
        return Base64.getEncoder().encodeToString(new byte[bytes]);
    }

    private static String jsonBody(String image, String mediaType) {
        return "{\"image\":\"" + image + "\",\"mediaType\":\"" + mediaType + "\"}";
    }

    private ResultActions scan(String token, String json) throws Exception {
        return mvc.perform(post("/api/v1/expenses/photo-scan").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String accessToken(String id) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"ok:" + id + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}
