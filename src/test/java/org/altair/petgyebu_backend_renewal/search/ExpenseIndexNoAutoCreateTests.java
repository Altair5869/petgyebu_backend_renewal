package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import java.time.LocalDate;
import java.util.List;
import org.altair.petgyebu_backend_renewal.expense.Category;
import org.altair.petgyebu_backend_renewal.expense.Expense;
import org.altair.petgyebu_backend_renewal.support.NoriElasticsearch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// 별칭이 없을 때 ES가 `expenses` 인덱스를 몰래 만들면 안 된다. 인덱스 상태를 바꾸므로 전용 컨테이너를 쓴다.
@Testcontainers
@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "petgyebu.search.outbox.poll-interval=1h"})
class ExpenseIndexNoAutoCreateTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Container
    @ServiceConnection
    static ElasticsearchContainer es = NoriElasticsearch.container();

    @Autowired ExpenseIndex index;
    @Autowired ElasticsearchClient client;

    @Test
    void applyWithoutAliasFailsInsteadOfAutoCreatingAnIndex() throws Exception {
        client.indices().delete(d -> d.index("expenses_v1").ignoreUnavailable(true));
        Expense e = new Expense(1L, 1L, 1000, LocalDate.parse("2026-10-13"), Category.FOOD, "사료", null, null, null);

        assertThatThrownBy(() -> index.apply(List.of(e), List.of())).isInstanceOf(IllegalStateException.class);

        assertThat(client.indices().exists(x -> x.index("expenses")).value()).isFalse();
    }
}
