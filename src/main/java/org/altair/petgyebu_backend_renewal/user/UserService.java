package org.altair.petgyebu_backend_renewal.user;

import java.util.Set;
import org.altair.petgyebu_backend_renewal.auth.AppleAccountRevoker;
import org.altair.petgyebu_backend_renewal.auth.Provider;
import org.altair.petgyebu_backend_renewal.budget.MonthlyBudgetRepository;
import org.altair.petgyebu_backend_renewal.common.ApiException;
import org.altair.petgyebu_backend_renewal.common.DbErrors;
import org.altair.petgyebu_backend_renewal.expense.ExpenseRepository;
import org.altair.petgyebu_backend_renewal.goal.CategoryGoalRepository;
import org.altair.petgyebu_backend_renewal.photoscan.PhotoScanUsageRepository;
import org.altair.petgyebu_backend_renewal.search.SearchSync;
import org.altair.petgyebu_backend_renewal.stats.StatsCache;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class UserService {

    private static final Set<String> PET_TYPES = Set.of("CAT", "DOG");
    private static final int WITHDRAW_ATTEMPTS = 3;
    private static final int MAX_APPLE_CODE_LENGTH = 4096;

    private final UserRepository users;
    private final ExpenseRepository expenses;
    private final CategoryGoalRepository goals;
    private final MonthlyBudgetRepository budgets;
    private final PhotoScanUsageRepository photoScanUsage;
    private final TransactionTemplate tx;
    private final AppleAccountRevoker appleRevoker;
    private final StatsCache statsCache;
    private final SearchSync searchSync;

    public UserService(UserRepository users, ExpenseRepository expenses, CategoryGoalRepository goals,
            MonthlyBudgetRepository budgets, PhotoScanUsageRepository photoScanUsage, TransactionTemplate tx,
            AppleAccountRevoker appleRevoker, StatsCache statsCache, SearchSync searchSync) {
        this.users = users;
        this.expenses = expenses;
        this.goals = goals;
        this.budgets = budgets;
        this.photoScanUsage = photoScanUsage;
        this.tx = tx;
        this.appleRevoker = appleRevoker;
        this.statsCache = statsCache;
        this.searchSync = searchSync;
    }

    // 인증 직후 행이 사라졌다면(동시 탈퇴) 종료된 로그인과 같이 취급한다.
    @Transactional(readOnly = true)
    public User me(long userId) {
        return users.findById(userId).orElseThrow(ApiException::unauthorized);
    }

    // 사진 인식 횟수 → 지출 → 월 예산 → 카테고리 목표 → 사용자 순으로 한 트랜잭션에서 삭제한다. 어느 단계든 실패하면 모두 롤백된다.
    // 목표 PUT은 행을 잠그지 않고 한 문장씩 실행하므로 이 순서는 교착 상태와 무관하다(목표 PUT 잠금을 없앤 뒤에도 그대로 둔다).
    // 삭제 도중 같은 사용자의 지출·목표·예산이 끼어들어 FK 위반이 나면 새 트랜잭션으로 처음부터 다시 시도한다.
    // Apple 사용자는 먼저 새 인가 코드로 Apple 토큰을 철회한다. 철회는 외부 호출이므로 DB 트랜잭션 밖에서 하고,
    // 실패하면 아무것도 삭제하지 않는다. 사용자 행이 이미 없으면(재시도·동시 탈퇴) Apple을 부르지 않고 그대로 끝낸다.
    public void withdraw(long userId, String appleAuthorizationCode) {
        User user = users.findById(userId).orElse(null);
        if (user == null) {
            return;
        }
        if (Provider.APPLE.name().equals(user.provider())) {
            if (appleAuthorizationCode == null || appleAuthorizationCode.isBlank()
                    || appleAuthorizationCode.length() > MAX_APPLE_CODE_LENGTH) {
                throw ApiException.invalidRequest("appleAuthorizationCode", "Apple 재인증 코드가 필요합니다.");
            }
            appleRevoker.revoke(appleAuthorizationCode, user.providerUserId());
        }
        for (int attempt = 1; ; attempt++) {
            try {
                tx.executeWithoutResult(status -> {
                    photoScanUsage.deleteAllOfUser(userId);
                    // 탈퇴 전에 읽은 행이 늦게 색인되는 경합을 막으려고 지운 지출마다 색인 반영 기록을 남긴다.
                    searchSync.recordChanged(expenses.deleteAllOfUser(userId));
                    budgets.deleteAllOfUser(userId);
                    goals.deleteAllOfUser(userId);
                    users.deleteUser(userId);
                });
                statsCache.evict(userId);
                searchSync.userWithdrawn(userId);
                return;
            } catch (DataIntegrityViolationException e) {
                if (attempt >= WITHDRAW_ATTEMPTS || !DbErrors.isForeignKeyViolation(e)) {
                    throw e;
                }
            }
        }
    }

    // users.pet_type만 바꾼다. 지출·예산은 건드리지 않는다. 대소문자를 구분하고 null로 되돌리지 않는다.
    @Transactional
    public User selectPet(long userId, PetRequest request) {
        validatePetType(request.petType());
        if (users.updatePetType(userId, request.petType()) == 0) {
            throw ApiException.unauthorized();
        }
        return me(userId);
    }

    private void validatePetType(String petType) {
        if (!PET_TYPES.contains(petType)) {
            throw ApiException.invalidRequest("petType", "CAT 또는 DOG만 허용합니다.");
        }
    }
}
