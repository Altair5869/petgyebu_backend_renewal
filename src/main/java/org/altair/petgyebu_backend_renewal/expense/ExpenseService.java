package org.altair.petgyebu_backend_renewal.expense;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.altair.petgyebu_backend_renewal.common.DbErrors;
import org.altair.petgyebu_backend_renewal.common.Months;
import org.altair.petgyebu_backend_renewal.search.SearchSync;
import org.altair.petgyebu_backend_renewal.stats.StatsCache;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ExpenseService {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 50;
    // 사용자별 expenseDate 월의 지출 건수 상한. 월 화면들이 그 달 행을 모두 메모리로 읽으므로 한 사용자의 비용을 묶는다.
    static final int MONTHLY_EXPENSE_LIMIT = 1000;

    public record Page(List<Expense> items, String nextCursor) {
    }

    private final ExpenseRepository expenses;
    private final Clock clock;

    private final TransactionTemplate tx;
    private final StatsCache statsCache;
    private final SearchSync searchSync;

    public ExpenseService(ExpenseRepository expenses, Clock clock, TransactionTemplate tx, StatsCache statsCache,
            SearchSync searchSync) {
        this.expenses = expenses;
        this.clock = clock;
        this.tx = tx;
        this.statsCache = statsCache;
        this.searchSync = searchSync;
    }

    public record BatchResult(List<Expense> expenses, boolean created) {
    }

    // 묶음 요청 키 K와 항목 순번 i로 항목별 멱등 키를 만든다. DB 변경 없이 기존 (user_id, idempotency_key) 유니크 인덱스를 쓴다.
    static UUID itemKey(UUID batchKey, int index) {
        return UUID.nameUUIDFromBytes(("batch:" + batchKey + ":" + index).getBytes(StandardCharsets.UTF_8));
    }

    // 여러 건을 전부 저장하거나 한 건도 저장하지 않는다. requests는 컨트롤러에서 검증을 마쳤다(1~20건).
    // 키가 있으면 항목 키로 재요청을 판정한다. 단건 create와 같이 월 상한 확인과 키 조회는 트랜잭션 밖에서 한다.
    public BatchResult createAll(long userId, List<ExpenseRequest> requests, String idempotencyKey) {
        UUID batchKey = idempotencyKey == null ? null : ExpenseFields.idempotencyKey(idempotencyKey);
        int n = requests.size();
        if (batchKey != null) {
            List<Expense> replayed = findReplay(userId, batchKey, requests);
            if (replayed != null) {
                return new BatchResult(replayed, false);
            }
        }
        requireBatchHasRoom(userId, requests);
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<Expense> toSave = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            ExpenseRequest r = requests.get(i);
            toSave.add(new Expense(null, userId, r.amount(), r.date(), r.categoryOrDefault(), r.normalizedMemo(), now,
                    now, batchKey == null ? null : itemKey(batchKey, i)));
        }
        try {
            List<Expense> saved = tx.execute(status -> {
                List<Expense> rows = new ArrayList<>(n);
                for (Expense e : toSave) {
                    rows.add(expenses.save(e));
                }
                searchSync.recordChanged(rows.stream().map(Expense::id).toList());
                return rows;
            });
            statsCache.evict(userId);
            return new BatchResult(saved, true);
        } catch (DataIntegrityViolationException e) {
            // 인증 직후 동시 탈퇴로 사용자 행이 사라졌다면 단건과 같이 401. 트랜잭션은 이미 롤백됐다.
            if (DbErrors.isForeignKeyViolation(e)) {
                throw ApiException.unauthorized();
            }
            // 같은 키의 동시 요청이 먼저 커밋됐다. 새 트랜잭션에서 다시 읽어 같은 규칙으로 판정한다.
            if (batchKey != null && DbErrors.isUniqueViolation(e)) {
                List<Expense> replayed = findReplay(userId, batchKey, requests);
                if (replayed != null) {
                    return new BatchResult(replayed, false);
                }
            }
            throw e;
        }
    }

    // 항목 키 0..n과 키 n을 한 번에 읽는다. 기존 행이 없으면 null(새 요청).
    // 하나라도 있으면 재요청이다. 항목 수가 다르거나(키 n 존재, 0..n-1 누락) 내용이 다르면 409, 같으면 요청 순서대로 돌려준다.
    private List<Expense> findReplay(long userId, UUID batchKey, List<ExpenseRequest> requests) {
        int n = requests.size();
        List<UUID> keys = new ArrayList<>(n + 1);
        for (int i = 0; i <= n; i++) {
            keys.add(itemKey(batchKey, i));
        }
        Map<UUID, Expense> found = new HashMap<>();
        for (Expense e : expenses.findByUserIdAndIdempotencyKeyIn(userId, keys)) {
            found.put(e.idempotencyKey(), e);
        }
        if (found.isEmpty()) {
            return null;
        }
        if (found.containsKey(keys.get(n))) {
            throw ApiException.idempotencyKeyReused();
        }
        List<Expense> ordered = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Expense existing = found.get(keys.get(i));
            if (existing == null || !existing.sameContentAs(requests.get(i))) {
                throw ApiException.idempotencyKeyReused();
            }
            ordered.add(existing);
        }
        return ordered;
    }

    // 달별로 묶어 기존 건수 + 추가 건수가 상한을 넘으면 409. 단건과 같이 잠그지 않으므로 동시 요청만큼 근사치다.
    private void requireBatchHasRoom(long userId, List<ExpenseRequest> requests) {
        Map<YearMonth, Integer> added = new LinkedHashMap<>();
        for (ExpenseRequest r : requests) {
            added.merge(YearMonth.from(r.date()), 1, Integer::sum);
        }
        for (Map.Entry<YearMonth, Integer> month : added.entrySet()) {
            Months.Range range = Months.range(month.getKey());
            if (expenses.countInRange(userId, range.from(), range.to()) + month.getValue() > MONTHLY_EXPENSE_LIMIT) {
                throw ApiException.monthlyExpenseLimitExceeded();
            }
        }
    }

    public record CreateResult(Expense expense, boolean created) {
    }

    // request는 컨트롤러에서 검증을 마쳤다. idempotencyKey는 선택이고, 본문 검증이 키 검증·조회보다 먼저다.
    // 일부러 @Transactional을 쓰지 않는다. 키 충돌로 insert가 실패해도 다음 조회는 새 트랜잭션이다.
    public CreateResult create(long userId, ExpenseRequest request, String idempotencyKey) {
        UUID key = idempotencyKey == null ? null : ExpenseFields.idempotencyKey(idempotencyKey);
        if (key != null) {
            Optional<Expense> existing = expenses.findByUserIdAndIdempotencyKey(userId, key);
            if (existing.isPresent()) {
                return replay(existing.get(), request);
            }
        }
        LocalDate expenseDate = request.date();
        requireMonthHasRoom(userId, expenseDate);
        OffsetDateTime now = OffsetDateTime.now(clock);
        try {
            // 저장과 검색 색인 기록은 한 트랜잭션이다. 실패는 tx 밖으로 전파되므로 아래 catch가 새 트랜잭션에서 조회한다.
            Expense saved = tx.execute(status -> {
                Expense row = expenses.save(new Expense(null, userId, request.amount(), expenseDate,
                        request.categoryOrDefault(), request.normalizedMemo(), now, now, key));
                searchSync.recordChanged(List.of(row.id()));
                return row;
            });
            statsCache.evict(userId);
            return new CreateResult(saved, true);
        } catch (DataIntegrityViolationException e) {
            // 인증 직후 동시 탈퇴로 사용자 행이 사라졌다면 /users/me와 같이 401로 응답한다.
            if (DbErrors.isForeignKeyViolation(e)) {
                throw ApiException.unauthorized();
            }
            // 같은 키의 동시 요청이 먼저 저장됐다. 커밋된 행을 다시 읽어 같은 규칙으로 비교한다.
            if (key != null && DbErrors.isUniqueViolation(e)) {
                Optional<Expense> existing = expenses.findByUserIdAndIdempotencyKey(userId, key);
                if (existing.isPresent()) {
                    return replay(existing.get(), request);
                }
            }
            throw e;
        }
    }

    // 같은 키로 같은 내용이면 기존 지출, 다르면 409.
    private static CreateResult replay(Expense existing, ExpenseRequest request) {
        if (!existing.sameContentAs(request)) {
            throw ApiException.idempotencyKeyReused();
        }
        return new CreateResult(existing, false);
    }

    // 잠금 없이 건수만 확인한다. create는 트랜잭션 밖이라 count와 insert 사이에 커넥션을 잡지 않으므로,
    // 경계에서 동시에 처리 중인 생성 요청 수(인스턴스당 동시 요청 수 × 인스턴스 수)만큼 상한을 넘을 수 있다.
    // 한 번 넘으면 이후 요청은 모두 거부되므로 초과는 그 순간의 동시 요청 수로 끝난다.
    private void requireMonthHasRoom(long userId, LocalDate expenseDate) {
        Months.Range range = Months.range(YearMonth.from(expenseDate));
        if (expenses.countInRange(userId, range.from(), range.to()) >= MONTHLY_EXPENSE_LIMIT) {
            throw ApiException.monthlyExpenseLimitExceeded();
        }
    }

    public Expense get(long userId, long id) {
        return expenses.findByIdAndUserId(id, userId).orElseThrow(ApiException::expenseNotFound);
    }

    // 보낸 열만 한 UPDATE 문장으로 바꾸고 저장된 행을 돌려준다. 행을 미리 읽어 합치지 않으므로 잠금이 필요 없다.
    public Expense update(long userId, long id, ExpensePatch patch) {
        LocalDate newDate = patch.newDate();
        if (newDate != null) {
            // 다른 월로 옮길 때만 상한을 본다(같은 월 안의 수정은 건수가 늘지 않는다).
            // 생성과 같이 잠그지 않고 확인하므로, 그사이 다른 PATCH가 날짜를 바꾸면 상한이 근사치가 될 수 있다.
            Expense current = get(userId, id);
            if (!YearMonth.from(newDate).equals(YearMonth.from(current.expenseDate()))) {
                requireMonthHasRoom(userId, newDate);
            }
        }
        Expense updated = tx.execute(status -> {
            Expense row = expenses.update(id, userId, patch.amount().isPresent(), patch.amount().orElse(null),
                            patch.expenseDate().isPresent(), newDate, patch.category().isPresent(), patch.newCategory(),
                            patch.memo().isPresent(), patch.newMemo(), OffsetDateTime.now(clock))
                    .orElseThrow(ApiException::expenseNotFound);
            searchSync.recordChanged(List.of(id));
            return row;
        });
        statsCache.evict(userId);
        return updated;
    }

    public void delete(long userId, long id) {
        tx.executeWithoutResult(status -> {
            if (expenses.delete(id, userId) == 0) {
                throw ApiException.expenseNotFound();
            }
            searchSync.recordChanged(List.of(id));
        });
        statsCache.evict(userId);
    }

    // 중복 ID는 하나로 본다. 없는 ID와 다른 사용자의 ID는 건너뛰고 실제로 지운 건수를 돌려준다.
    public int deleteAll(long userId, List<Long> ids) {
        List<Long> deletedIds = tx.execute(status -> {
            List<Long> rows = expenses.deleteAllByIds(userId, ids.stream().distinct().toList());
            searchSync.recordChanged(rows);
            return rows;
        });
        int deleted = deletedIds.size();
        if (deleted > 0) {
            statsCache.evict(userId);
        }
        return deleted;
    }

    public Page list(long userId, String monthText, int limit, String cursor, String categoryText,
            String dateText) {
        YearMonth month = Months.parsePastOrCurrent(monthText, clock);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw ApiException.invalidRequest("limit", "1 이상 " + MAX_LIMIT + " 이하만 허용합니다.");
        }
        Category category = categoryText == null ? null : Category.parse(categoryText);
        LocalDate date = dateText == null ? null : parseDate(dateText, month);
        Cursor c = cursor == null ? null : Cursor.decode(cursor, userId, month);
        // date가 있으면 그 하루만 조회한다.
        Months.Range range = date == null ? Months.range(month) : new Months.Range(date, date.plusDays(1));
        // 한 건 더 읽어 다음 페이지가 실제로 있는지 확인한다.
        List<Expense> rows;
        if (category == null) {
            rows = c == null
                    ? expenses.findFirstPage(userId, range.from(), range.to(), limit + 1)
                    : expenses.findPageAfter(userId, range.from(), range.to(), c.expenseDate(), c.id(), limit + 1);
        } else {
            rows = c == null
                    ? expenses.findFirstPageInCategory(userId, range.from(), range.to(), category.name(), limit + 1)
                    : expenses.findPageAfterInCategory(userId, range.from(), range.to(), category.name(),
                            c.expenseDate(), c.id(), limit + 1);
        }
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        List<Expense> items = rows.subList(0, limit);
        Expense last = items.getLast();
        return new Page(items, new Cursor(userId, month, last.expenseDate(), last.id()).encode());
    }

    // YYYY-MM-DD 형식의 해당 월 날짜만 허용한다.
    private static LocalDate parseDate(String text, YearMonth month) {
        try {
            if (text.matches("\\d{4}-\\d{2}-\\d{2}")) {
                LocalDate date = LocalDate.parse(text);
                if (YearMonth.from(date).equals(month)) {
                    return date;
                }
            }
        } catch (DateTimeParseException ignored) {
            // 아래에서 동일한 오류로 처리한다.
        }
        throw ApiException.invalidRequest("date", "YYYY-MM-DD 형식의 그 달 날짜여야 합니다.");
    }

    // 발급한 사용자·월에서만 유효한 불투명 커서. base64url("userId:YYYY-MM:YYYY-MM-DD:id")
    record Cursor(long userId, YearMonth month, LocalDate expenseDate, long id) {

        String encode() {
            String raw = userId + ":" + month + ":" + expenseDate + ":" + id;
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
        }

        static Cursor decode(String token, long userId, YearMonth month) {
            Cursor cursor;
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8)
                        .split(":", -1);
                if (parts.length != 4) {
                    throw ApiException.invalidCursor();
                }
                cursor = new Cursor(Long.parseLong(parts[0]), YearMonth.parse(parts[1]), LocalDate.parse(parts[2]),
                        Long.parseLong(parts[3]));
            } catch (IllegalArgumentException | DateTimeParseException e) {
                throw ApiException.invalidCursor();
            }
            // 날짜가 월 안에 있어야 한다. 극단적인 날짜가 DB까지 가지 않게 막는다.
            if (cursor.userId != userId || !cursor.month.equals(month)
                    || !YearMonth.from(cursor.expenseDate).equals(month)) {
                throw ApiException.invalidCursor();
            }
            return cursor;
        }
    }
}
