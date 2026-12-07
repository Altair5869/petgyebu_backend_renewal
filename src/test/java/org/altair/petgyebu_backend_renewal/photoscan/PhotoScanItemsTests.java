package org.altair.petgyebu_backend_renewal.photoscan;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.altair.petgyebu_backend_renewal.expense.Category;
import org.junit.jupiter.api.Test;

class PhotoScanItemsTests {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 2);

    private static ScannedExpense raw(Long amount, String date, String merchant, String category, Boolean refund) {
        return new ScannedExpense(amount, date, merchant, category, refund);
    }

    private static ScannedExpense withDate(String date) {
        return raw(1000L, date, null, null, false);
    }

    private static List<PhotoScanItem> run(ScannedExpense... items) {
        return PhotoScanItems.normalize(List.of(items), TODAY);
    }

    @Test
    void 연도_없는_날짜는_오늘_이전으로_추론한다() {
        assertThat(run(withDate("12-30")).get(0).expenseDate()).isEqualTo(LocalDate.of(2026, 12, 30));
        assertThat(run(withDate("01-02")).get(0).expenseDate()).isEqualTo(TODAY);
        assertThat(run(withDate("01-03")).get(0).expenseDate()).isEqualTo(LocalDate.of(2026, 1, 3));
    }

    @Test
    void 읽을_수_없는_날짜는_오늘로_바꾼다() {
        assertThat(run(withDate("2026-02-30")).get(0).expenseDate()).isEqualTo(TODAY);
        assertThat(run(withDate(null)).get(0).expenseDate()).isEqualTo(TODAY);
        assertThat(run(withDate("abc")).get(0).expenseDate()).isEqualTo(TODAY);
    }

    @Test
    void 연도를_추론하거나_오늘로_채운_날짜는_추정으로_표시한다() {
        assertThat(run(withDate("12-30")).get(0).dateEstimated()).isTrue();
        assertThat(run(withDate("01-02")).get(0).dateEstimated()).isTrue();
        assertThat(run(withDate(null)).get(0).dateEstimated()).isTrue();
        assertThat(run(withDate("")).get(0).dateEstimated()).isTrue();
        assertThat(run(withDate("2026-02-30")).get(0).dateEstimated()).isTrue();
        assertThat(run(withDate("2026-12-30")).get(0).dateEstimated()).isFalse();
    }

    @Test
    void 범위를_벗어난_연도_포함_날짜는_제외한다() {
        assertThat(run(withDate("2027-01-05"))).isEmpty();
        assertThat(run(withDate("1999-12-31"))).isEmpty();
        assertThat(run(withDate("2027-01-02")).get(0).expenseDate()).isEqualTo(TODAY);
    }

    @Test
    void 금액_범위를_벗어나면_제외한다() {
        assertThat(run(raw(null, null, null, null, false))).isEmpty();
        assertThat(run(raw(0L, null, null, null, false))).isEmpty();
        assertThat(run(raw(-1L, null, null, null, false))).isEmpty();
        assertThat(run(raw(100_000_001L, null, null, null, false))).isEmpty();
        assertThat(run(raw(100_000_000L, null, null, null, false))).hasSize(1);
    }

    @Test
    void 환불은_제외한다() {
        assertThat(run(raw(1000L, null, null, null, true))).isEmpty();
        assertThat(run(raw(1000L, null, null, null, null))).hasSize(1);
    }

    @Test
    void 카테고리는_대소문자_무시로_맞추고_모르면_null() {
        assertThat(run(raw(1000L, null, null, "cafe", false)).get(0).category()).isEqualTo(Category.CAFE);
        assertThat(run(raw(1000L, null, null, "COFFEE", false)).get(0).category()).isNull();
        assertThat(run(raw(1000L, null, null, null, false)).get(0).category()).isNull();
    }

    @Test
    void 가게_이름은_공백이면_null_길면_100_코드_포인트로_자른다() {
        assertThat(run(raw(1000L, null, "   ", null, false)).get(0).merchant()).isNull();
        String long101 = "가😀".repeat(50) + "나";
        String merchant = run(raw(1000L, null, long101, null, false)).get(0).merchant();
        assertThat(merchant.codePointCount(0, merchant.length())).isEqualTo(100);
        assertThat(long101.startsWith(merchant)).isTrue();
    }

    @Test
    void 최대_20건만_순서대로_돌려준다() {
        List<ScannedExpense> many = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            many.add(raw(i * 100L, null, null, null, false));
        }
        List<PhotoScanItem> result = PhotoScanItems.normalize(many, TODAY);
        assertThat(result).hasSize(20);
        assertThat(result.get(0).amount()).isEqualTo(100L);
        assertThat(result.get(19).amount()).isEqualTo(2000L);
    }
}
