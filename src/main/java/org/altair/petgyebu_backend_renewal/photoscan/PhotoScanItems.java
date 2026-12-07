package org.altair.petgyebu_backend_renewal.photoscan;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.altair.petgyebu_backend_renewal.expense.Category;
import org.altair.petgyebu_backend_renewal.expense.ExpenseFields;

// 모델이 준 원본을 지출 규칙(금액·날짜·카테고리·메모)에 맞게 거른다. 규칙을 못 맞추는 항목은 버린다.
public final class PhotoScanItems {

    static final int MAX_ITEMS = 20;
    static final long MAX_AMOUNT = 100_000_000L;

    private static final Pattern FULL_DATE = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern MONTH_DAY = Pattern.compile("(\\d{2})-(\\d{2})");

    private PhotoScanItems() {
    }

    public static List<PhotoScanItem> normalize(List<ScannedExpense> raw, LocalDate today) {
        List<PhotoScanItem> items = new ArrayList<>();
        if (raw == null) {
            return items;
        }
        for (ScannedExpense expense : raw) {
            if (items.size() >= MAX_ITEMS) {
                break;
            }
            if (expense == null || Boolean.TRUE.equals(expense.refund())) {
                continue;
            }
            Long amount = expense.amount();
            if (amount == null || amount < 1 || amount > MAX_AMOUNT) {
                continue;
            }
            ResolvedDate resolved = resolveDate(expense.date(), today);
            LocalDate date = resolved.date();
            // 연도까지 읽었는데 범위 밖이면 잘못 읽은 것이므로 오늘로 바꾸지 않고 버린다.
            if (date.isBefore(ExpenseFields.MIN_DATE) || date.isAfter(today)) {
                continue;
            }
            items.add(new PhotoScanItem(amount, date, resolved.estimated(), category(expense.category()),
                    merchant(expense.merchant())));
        }
        return items;
    }

    private record ResolvedDate(LocalDate date, boolean estimated) {
    }

    // 연도 없는 "MM-DD"는 오늘 이전의 가장 가까운 날짜로 본다. 못 읽은 값은 오늘이다. 둘 다 추정으로 표시한다.
    // 연도 있는 날짜는 범위 검사를 호출한 쪽에 맡기려고 그대로 돌려준다.
    private static ResolvedDate resolveDate(String text, LocalDate today) {
        ResolvedDate todayEstimate = new ResolvedDate(today, true);
        if (text == null) {
            return todayEstimate;
        }
        String trimmed = text.trim();
        try {
            Matcher full = FULL_DATE.matcher(trimmed);
            if (full.matches()) {
                return new ResolvedDate(LocalDate.of(Integer.parseInt(full.group(1)),
                        Integer.parseInt(full.group(2)), Integer.parseInt(full.group(3))), false);
            }
            Matcher monthDay = MONTH_DAY.matcher(trimmed);
            if (monthDay.matches()) {
                MonthDay md = MonthDay.of(Integer.parseInt(monthDay.group(1)), Integer.parseInt(monthDay.group(2)));
                LocalDate candidate = md.atYear(today.getYear());
                return new ResolvedDate(candidate.isAfter(today) ? md.atYear(today.getYear() - 1) : candidate, true);
            }
        } catch (DateTimeException e) {
            return todayEstimate;
        }
        return todayEstimate;
    }

    private static Category category(String text) {
        if (text == null) {
            return null;
        }
        for (Category category : Category.values()) {
            if (category.name().equalsIgnoreCase(text.trim())) {
                return category;
            }
        }
        return null;
    }

    private static String merchant(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.codePointCount(0, trimmed.length()) <= ExpenseFields.MEMO_MAX_CODE_POINTS) {
            return trimmed;
        }
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, ExpenseFields.MEMO_MAX_CODE_POINTS));
    }
}
