package org.altair.petgyebu_backend_renewal.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class MemoSearchQueryTests {

    @Test
    void stripsAndAcceptsFiftyCodePoints() {
        assertThat(MemoSearchQuery.parse("  사료 ").text()).isEqualTo("사료");
        assertThat(MemoSearchQuery.parse("가".repeat(50)).text()).hasSize(50);
    }

    @Test
    void rejectsBlankTooLongAndNul() {
        for (String raw : new String[] {null, "", "   ", "가".repeat(51), "😀".repeat(51), "a\u0000b"}) {
            assertThatThrownBy(() -> MemoSearchQuery.parse(raw)).isInstanceOfSatisfying(ApiException.class, e -> {
                assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.code()).isEqualTo("INVALID_REQUEST");
                assertThat(e.fields()).extracting(f -> f.field()).containsExactly("q");
            });
        }
    }

    @Test
    void countsCodePointsNotChars() {
        assertThat(MemoSearchQuery.parse("😀".repeat(50)).text()).isNotNull();
    }

    @Test
    void escapesLikeWildcards() {
        assertThat(MemoSearchQuery.parse("50%_off\\").likePattern()).isEqualTo("%50\\%\\_off\\\\%");
    }
}
