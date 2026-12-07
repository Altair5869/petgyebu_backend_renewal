package org.altair.petgyebu_backend_renewal.photoscan;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest
class PhotoScanUsageRepositoryTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    private static final LocalDate DAY = LocalDate.of(2026, 12, 7);

    @Autowired PhotoScanUsageRepository usage;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE photo_scan_usage, expenses, category_goals, monthly_budgets, users RESTART IDENTITY");
        jdbc.update("INSERT INTO users (provider, provider_user_id, last_login_time) VALUES ('KAKAO', 'a', now()), ('KAKAO', 'b', now())");
    }

    @Test
    void sameUserAndDateCountsUp() {
        assertThat(usage.incrementAndGet(1, DAY)).isEqualTo(1);
        assertThat(usage.incrementAndGet(1, DAY)).isEqualTo(2);
    }

    @Test
    void newDateStartsFromOneAgain() {
        usage.incrementAndGet(1, DAY);
        usage.incrementAndGet(1, DAY);

        assertThat(usage.incrementAndGet(1, DAY.plusDays(1))).isEqualTo(1);
        assertThat(usage.incrementAndGet(1, DAY)).isEqualTo(3);
    }

    @Test
    void usersDoNotAffectEachOther() {
        usage.incrementAndGet(1, DAY);
        usage.incrementAndGet(1, DAY);

        assertThat(usage.incrementAndGet(2, DAY)).isEqualTo(1);
    }

    @Test
    void deleteAllOfUserRemovesOnlyThatUsersRows() {
        usage.incrementAndGet(1, DAY);
        usage.incrementAndGet(1, DAY.plusDays(1));
        usage.incrementAndGet(2, DAY);

        assertThat(usage.deleteAllOfUser(1)).isEqualTo(2);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM photo_scan_usage", Integer.class)).isEqualTo(1);
    }
}
