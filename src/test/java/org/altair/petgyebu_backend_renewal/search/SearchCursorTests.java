package org.altair.petgyebu_backend_renewal.search;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Base64;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.junit.jupiter.api.Test;

class SearchCursorTests {

    private final MemoSearchQuery q = MemoSearchQuery.parse("사료");

    private String token() {
        return new SearchCursor(1, SearchCursor.hash(q), LocalDate.of(2026, 10, 2), 7).encode();
    }

    @Test
    void cursorRoundTripsAndHidesQuery() {
        String t = token();
        assertThat(new String(Base64.getUrlDecoder().decode(t), UTF_8)).doesNotContain("사료");
        SearchCursor c = SearchCursor.decode(t, 1, q);
        assertThat(c.id()).isEqualTo(7);
        assertThat(c.expenseDate()).isEqualTo(LocalDate.of(2026, 10, 2));
        assertThat(SearchCursor.hash(q)).hasSize(16).matches("[0-9a-f]+");
    }

    @Test
    void cursorRejectsOtherUserOtherQueryAndGarbage() {
        String t = token();
        String malformed = Base64.getUrlEncoder().withoutPadding().encodeToString("1:x:2026-10-02".getBytes(UTF_8));
        for (Runnable r : new Runnable[] {
                () -> SearchCursor.decode(t, 2, q),
                () -> SearchCursor.decode(t, 1, MemoSearchQuery.parse("간식")),
                () -> SearchCursor.decode("!!", 1, q),
                () -> SearchCursor.decode(malformed, 1, q)}) {
            assertThatThrownBy(r::run).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.code()).isEqualTo("INVALID_CURSOR"));
        }
    }
}
