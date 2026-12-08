package org.altair.petgyebu_backend_renewal.expense;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.altair.petgyebu_backend_renewal.support.MutableClock;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 묶음 생성 서비스(ExpenseService.createAll). TestAuthConfig.START = 서울 2026-10-13 09:00
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestAuthConfig.class)
class ExpenseBatchServiceTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired ExpenseService service;
    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() throws Exception {
        jdbc.execute("TRUNCATE photo_scan_usage, expenses, category_goals, monthly_budgets, users RESTART IDENTITY");
        clock.set(TestAuthConfig.START);
        // 로그인으로 사용자 1을 만든다.
        mvc.perform(post("/api/v1/auth/login/kakao").contentType(MediaType.APPLICATION_JSON)
                .content("{\"credential\":\"ok:a\"}")).andExpect(status().isOk());
    }

    @Test
    void savesAllInRequestOrder() {
        ExpenseService.BatchResult result = service.createAll(1, three(), UUID.randomUUID().toString());

        assertThat(result.created()).isTrue();
        assertThat(result.expenses()).extracting(Expense::amount).containsExactly(1000L, 2000L, 3000L);
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void sameKeyAndBodyReturnsSameRowsWithoutInserting() {
        String key = UUID.randomUUID().toString();
        ExpenseService.BatchResult first = service.createAll(1, three(), key);

        ExpenseService.BatchResult replay = service.createAll(1, three(), key);

        assertThat(replay.created()).isFalse();
        assertThat(replay.expenses()).extracting(Expense::id).containsExactlyElementsOf(
                first.expenses().stream().map(Expense::id).toList());
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void sameKeyWithDifferentAmountIs409() {
        String key = UUID.randomUUID().toString();
        service.createAll(1, three(), key);

        assertReused(() -> service.createAll(1, List.of(req(1000, "2026-10-13"), req(2000, "2026-10-13"),
                req(3500, "2026-10-13")), key));
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void sameKeyWithFewerItemsIs409() {
        String key = UUID.randomUUID().toString();
        service.createAll(1, three(), key);

        assertReused(() -> service.createAll(1, three().subList(0, 2), key));
        assertThat(rows()).isEqualTo(3);
    }

    @Test
    void sameKeyWithMoreItemsIs409() {
        String key = UUID.randomUUID().toString();
        service.createAll(1, three().subList(0, 2), key);

        assertReused(() -> service.createAll(1, three(), key));
        assertThat(rows()).isEqualTo(2);
    }

    @Test
    void monthlyLimitOnOneOfTwoMonthsRejectsWholeBatch() {
        jdbc.batchUpdate("INSERT INTO expenses (user_id, amount, expense_date, category) "
                + "VALUES (1, 1000, ?::date, 'FOOD')", Collections.nCopies(999, new Object[] {"2026-11-01"}));

        assertThatThrownBy(() -> service.createAll(1, List.of(req(1, "2026-11-02"), req(2, "2026-12-01"),
                req(3, "2026-11-03")), UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo("MONTHLY_EXPENSE_LIMIT_EXCEEDED"));
        assertThat(rows()).isEqualTo(999);
    }

    @Test
    void batchReachingExactlyTheMonthlyLimitIsAllowed() {
        jdbc.batchUpdate("INSERT INTO expenses (user_id, amount, expense_date, category) "
                + "VALUES (1, 1000, ?::date, 'FOOD')", Collections.nCopies(999, new Object[] {"2026-11-01"}));

        var saved = service.createAll(1, List.of(req(1, "2026-11-02")), UUID.randomUUID().toString());

        assertThat(saved.expenses()).hasSize(1);
        assertThat(rows()).isEqualTo(1000);
    }

    @Test
    void failureMidwayRollsBackAllAndIs401() {
        // 777원 행을 넣기 직전에 사용자를 지워 FK 위반을 일으킨다. 앞의 행은 이미 들어간 뒤라 롤백을 확인할 수 있다.
        jdbc.execute("""
                CREATE FUNCTION vanish_user() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  DELETE FROM users WHERE id = NEW.user_id;
                  RETURN NEW;
                END $$""");
        jdbc.execute("""
                CREATE TRIGGER vanish_user BEFORE INSERT ON expenses
                FOR EACH ROW WHEN (NEW.amount = 777) EXECUTE FUNCTION vanish_user()""");
        try {
            assertThatThrownBy(() -> service.createAll(1, List.of(req(1000, "2026-10-13"), req(777, "2026-10-13"),
                    req(3000, "2026-10-13")), UUID.randomUUID().toString()))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.code()).isEqualTo("UNAUTHORIZED"));
        } finally {
            jdbc.execute("DROP TRIGGER vanish_user ON expenses");
            jdbc.execute("DROP FUNCTION vanish_user()");
        }
        assertThat(rows()).isZero();
    }

    @Test
    void withoutKeyEveryCallSavesAgain() {
        service.createAll(1, three(), null);
        ExpenseService.BatchResult second = service.createAll(1, three(), null);

        assertThat(second.created()).isTrue();
        assertThat(rows()).isEqualTo(6);
    }

    @Test
    void malformedKeyIs400() {
        assertThatThrownBy(() -> service.createAll(1, three(), "not-a-uuid"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("INVALID_REQUEST");
                    assertThat(e.fields().get(0).field()).isEqualTo("Idempotency-Key");
                });
        assertThat(rows()).isZero();
    }

    @Test
    void itemKeyIsStableLowercaseNameUuid() {
        UUID k = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        assertThat(ExpenseService.itemKey(k, 2)).isEqualTo(UUID.nameUUIDFromBytes(
                "batch:123e4567-e89b-12d3-a456-426614174000:2".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThat(ExpenseService.itemKey(k, 0)).isNotEqualTo(ExpenseService.itemKey(k, 1));
    }

    private static List<ExpenseRequest> three() {
        return List.of(req(1000, "2026-10-13"), req(2000, "2026-10-13"), req(3000, "2026-10-13"));
    }

    private static ExpenseRequest req(long amount, String date) {
        return new ExpenseRequest(amount, date, "FOOD", null);
    }

    private static void assertReused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED"));
    }

    private int rows() {
        return jdbc.queryForObject("SELECT count(*) FROM expenses", Integer.class);
    }
}
