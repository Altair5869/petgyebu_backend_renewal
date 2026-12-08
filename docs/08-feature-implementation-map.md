# 기능 구현 맵: Petgyebu 리뉴얼 MVP

- 갱신: 2026-10-11
- 기준: [리뉴얼 개발 기준](00-renewal-development-guide.md), [기능명세](02-requirements-features.md), [스프린트 계획](06-sprint-plan.md)
- 상태: 구현 범위·의존 관계를 보여주는 계획. 현재 코드의 구현 완료 표시가 아니다.
- API 접두사: `/api/v1`; `{month}`는 `YYYY-MM`이다. **23개 동작, 18개 고유 경로, 5개 논리 테이블**이다.

## 1. 기능과 구현 책임

| 기능 | 스프린트 | 서버 책임 | 사용하는 데이터 |
|---|---:|---|---|
| `F-M01` 계정·인증 | 0 | 카카오·구글·Apple·심사용(`DEMO`) 계정 식별, 자체 토큰 발급·교체·무효화, 한 활성 로그인, 내 정보, 탈퇴 트랜잭션 | `users`; 탈퇴 시 `expenses`, `monthly_budgets`, `category_goals` 명시적 삭제 |
| `F-M02` 펫 선택 | 1 | `CAT`·`DOG` 선택·변경. 별도 펫 테이블과 성장 계산 없음 | `users.pet_type` |
| `F-M03` 수동 지출 | 1 | 생성·월별 커서 목록·단건 조회·부분 수정·삭제·묶음 삭제(`POST /expenses/batch-delete`), 입력 검증, 사용자 소유권 확인 | `expenses` |
| `F-M04` 월 예산 | 2 | 월별 예산 조회, 2000-01~현재 월 설정·변경(과거 월 정정 포함), 동시 PUT의 단일 upsert | `monthly_budgets` |
| `F-M06` 현재 홈 | 2 | 현재 월의 지출 합계·예산 잔액·사용률·펫 상태 계산, 미설정 온보딩 오류 | `users`, `expenses`, `monthly_budgets` |
| `F-M05` 월별 통계 | 3 | 현재·과거 월 총액·건수·카테고리 금액·건수·비중 계산. 과거 월 펫 응답 없음 | `expenses`, `monthly_budgets` |
| `F-M08` 카테고리 목표 | 후속 | 월별 카테고리 목표 설정·변경·삭제, 목표 합 ≤ 예산(잠금 없는 입력 가드, 동시 PUT 초과는 `goalsExceedBudget`으로 표시), 사용 현황 조회, 월 지출 목록의 카테고리 필터 | `category_goals`, `expenses`, `monthly_budgets` |
| `F-M09` 달력 보기 | 후속 | 월별 날짜별 지출 합계(도메인 객체가 `findDayAmounts` 행으로 계산), 월 지출 목록의 `date` 필터(조회 범위를 그날로 좁힘) | `expenses` |
| `F-M07` 소비 인사이트 | 후속 | 이번 주·지난주 같은 요일 범위 카테고리 비교, 현재 월 예산 소진 예측. 펫·예산 없이도 200 | `expenses`, `monthly_budgets` |
| `F-M10` 사진으로 지출 채우기 | 후속 | 사진 한 장을 Anthropic으로 읽어 지출 후보 목록 반환(저장은 앱이 `POST /expenses` 또는 묶음 저장 `POST /expenses/batch`로), 사용자별 하루 호출 한도, 한도·장애 오류 | `photo_scan_usage` |

API 계층은 인증된 사용자와 입력을 확인하고, 월 집계 계층은 같은 사용자·월 범위의 DB 원본 값으로 홈과 통계를 계산한다. 특정 클래스명·패키지나 토큰·커서의 내부 인코딩은 이 문서에서 고정하지 않는다. 스키마와 인덱스는 `09-db-design.md`를 따르며, 계약이 충돌하면 `00`의 데이터 계약을 우선한다.

## 2. API 전체 목록

| # | 기능 | 메서드 | 경로 | 요청·응답 핵심 | 데이터 |
|---:|---|---|---|---|---|
| 1 | `F-M01` | POST | `/api/v1/auth/login/{provider}` | 카카오·구글·Apple·심사용(`demo`) 로그인 → `accessToken`, `refreshToken`, `accessExpiresInSeconds`. 본문 `{credential}` — 카카오 액세스 토큰·구글 ID 토큰·Apple identity token·데모 비밀번호, 4,096자 이하(초과 시 `400 INVALID_REQUEST`) | `users` |
| 2 | `F-M01` | POST | `/api/v1/auth/refresh` | 현재 `refreshToken` → 두 토큰 교체, `accessExpiresInSeconds` | `users` |
| 3 | `F-M01` | POST | `/api/v1/auth/logout` | 현재 `refreshToken`으로 활성 로그인 종료 → 204 | `users` |
| 4 | `F-M01` | GET | `/api/v1/users/me` | `id`, `provider`(`KAKAO\|GOOGLE\|APPLE\|DEMO`), `petType`(`CAT\|DOG`); 선택 전 `petType: null` | `users` |
| 5 | `F-M01` | DELETE | `/api/v1/users/me` | 사진 인식 호출 수 → 지출 → 월 예산 → 카테고리 목표 → 사용자 순으로 한 트랜잭션에서 탈퇴 → 204. 선택 본문 `{appleAuthorizationCode}`는 Apple 사용자만 필수이며 Apple 토큰 철회 뒤 삭제한다. 오류: `400 INVALID_REQUEST`(코드 누락·빈 값·4,096자 초과), `400 APPLE_REAUTH_FAILED`(재인증 실패), `503 SOCIAL_LOGIN_UNAVAILABLE`(Apple 장애·키 누락). 오류 시 아무것도 삭제하지 않는다 | 5개 테이블 |
| 6 | `F-M02` | PUT | `/api/v1/users/me/pet` | `petType: CAT\|DOG` 선택·변경 → 갱신된 내 정보. 생략·`null`·그 밖의 값(대소문자 구분)은 400 `INVALID_REQUEST`(`petType`, `CAT 또는 DOG만 허용합니다.`), 문자열이 아니면 `형식이 올바르지 않습니다.` | `users` |
| 7 | `F-M06` | GET | `/api/v1/home` | 현재 월의 `month`, `petType`, `petState`, `budgetAmount`, `spentAmount`, `usagePercent`, `budgetBalanceAmount` | `users`, `expenses`, `monthly_budgets` |
| 8 | `F-M04` | GET | `/api/v1/months/{month}/budget` | 해당 월 `{month, amount}`; 미설정이면 `amount: null`. 2000-01~현재 월 밖·형식 오류는 400 `month` | `monthly_budgets` |
| 9 | `F-M04` | PUT | `/api/v1/months/{month}/budget` | 2000-01~현재 월을 `{amount}`로 생성·변경 → `{month, amount}`, 항상 200. 본문 `amount` 검증(1~100000000 정수)이 `month`보다 먼저다. 미래 월은 400 `month` | `monthly_budgets` |
| 10 | `F-M03` | POST | `/api/v1/expenses` | `amount`, `expenseDate`, 선택 `category`·`memo` → 지출 응답, 201. 그 월 1,000건이면 409 `MONTHLY_EXPENSE_LIMIT_EXCEEDED` | `expenses` |
| 11 | `F-M03` | GET | `/api/v1/months/{month}/expenses` | `limit`, `cursor`, 선택 `category`·`date` → `items`, `nextCursor` | `expenses` |
| 12 | `F-M03` | GET | `/api/v1/expenses/{expenseId}` | 본인 지출 단건·수정 초기값 → 지출 응답 | `expenses` |
| 13 | `F-M03` | PATCH | `/api/v1/expenses/{expenseId}` | 전달한 필드만 수정, 날짜의 월 이동 가능 → 지출 응답. 옮길 월이 1,000건이면 409 `MONTHLY_EXPENSE_LIMIT_EXCEEDED` | `expenses` |
| 14 | `F-M03` | DELETE | `/api/v1/expenses/{expenseId}` | 본인 지출 삭제 → 204 | `expenses` |
| 15 | `F-M05` | GET | `/api/v1/months/{month}/stats` | 월별 숫자 통계와 카테고리 금액·건수·비중, 펫 필드 없음 | `expenses`, `monthly_budgets` |
| 16 | `F-M07` | GET | `/api/v1/insights` | `today`, `weekly`(`thisWeek`, `lastWeek`, `categories`), `forecast`(`status`, `dailyAverageAmount`, `exhaustionDate`). 펫·예산 없어도 200 | `expenses`, `monthly_budgets` |
| 17 | `F-M08` | GET | `/api/v1/months/{month}/category-goals` | `month`, `budgetAmount`, `goalTotalAmount`, `goalsExceedBudget`, `goals`(`category`, `goalAmount`, `spentAmount`, `remainingAmount`, `usagePercent`). 목표·예산 없어도 200 | `category_goals`, `expenses`, `monthly_budgets` |
| 18 | `F-M08` | PUT | `/api/v1/months/{month}/category-goals/{category}` | `{amount}` → `{month, category, amount}`, 항상 200. 검사 순서 본문 → `month` → `category` → 예산. 예산 없음 409 `BUDGET_REQUIRED`, 합 초과 409 `CATEGORY_GOALS_EXCEED_BUDGET` | `category_goals`, `monthly_budgets` |
| 19 | `F-M08` | DELETE | `/api/v1/months/{month}/category-goals/{category}` | 본인 목표 삭제 → 204, 없어도 204 | `category_goals` |
| 20 | `F-M09` | GET | `/api/v1/months/{month}/daily-totals` | `month`, `days`(`date`, `spentAmount`, `expenseCount`), 지출 있는 날만 `date` 오름차순, 없으면 `[]`. 합은 통계와 같음 | `expenses` |
| 21 | `F-M10` | POST | `/api/v1/expenses/photo-scan` | 본문 `{image(base64), mediaType(image/jpeg\|image/png)}` → `{items:[{amount, expenseDate, dateEstimated, category, merchant}]}`, 200. 사진은 5MB 이하(모든 API의 요청 본문은 8MB 이하이며 넘으면 읽기 전에 필드 없는 400 `INVALID_REQUEST`), 환불은 제외, 연도 추론·날짜 누락은 `dateEstimated: true`, 읽은 항목이 없으면 `items: []`. 사용자·서울 날짜별 하루 한도(기본 30회)를 넘으면 429 `PHOTO_SCAN_LIMIT_EXCEEDED`, 키 누락·Anthropic 장애는 503 `PHOTO_SCAN_UNAVAILABLE`(호출은 센다). 사진은 저장하지 않는다 | `photo_scan_usage` |
| 22 | `F-M10` | POST | `/api/v1/expenses/batch` | `{expenses:[{amount, expenseDate, category?, memo?}]}` 1~20건 → `{expenses:[지출...]}`, 201(같은 `Idempotency-Key`·내용 재요청은 200). 전부 저장하거나 0건 저장. 오류: `400 INVALID_REQUEST`(`expenses`, `expenses[i].<필드>`), `409 IDEMPOTENCY_KEY_REUSED`, `409 MONTHLY_EXPENSE_LIMIT_EXCEEDED`(어느 달이든 1,000건 초과) | `expenses` |
| 23 | `F-M03` | POST | `/api/v1/expenses/batch-delete` | `{ids:[양의 정수...]}` 1~100건(중복은 하나로) → `{deletedCount}`, 200. 없는 ID·다른 사용자의 ID는 건너뛰고 404 없음. 오류: `400 INVALID_REQUEST`(`ids`, `ids[i]`) | `expenses` |

`PUT /users/me/pet`, 지출 조회·수정, 예산 조회·PUT, 목표 조회·PUT, 홈·통계 조회 등 본문이 있는 성공 응답은 200이다. 지출 생성은 201, 지출 삭제·목표 삭제·로그아웃·탈퇴는 204다. 로그인·갱신의 응답 필드와 오류 계약은 `00`을 따른다.

## 3. 요청·응답과 오류의 공통 계약

### 인증과 진입

- 액세스 토큰은 15분, 리프레시 토큰은 마지막 사용 후 30일 유효하다. 갱신은 리프레시 토큰을 교체한다. 새 로그인·로그아웃·탈퇴 후 이전 액세스 토큰도 현재 `active_session_id`와 불일치해 거부된다.
- 앱은 `GET /users/me`로 펫을 확인하고 현재 월 예산을 조회한 뒤 홈에 들어간다. `GET /home`은 현재 월만 반환한다. 펫이 없으면 409 `PET_REQUIRED`, 현재 월 예산이 없으면 409 `BUDGET_REQUIRED`다. 둘 다 없으면 펫 선택을 먼저 안내한다.
- 공급자는 `KAKAO`, `GOOGLE`, `APPLE`, `DEMO`만 사용하고 각 공급자의 사용자 ID는 `provider_user_id`에 저장한다. 같은 사람이 다른 공급자를 쓰면 별도 계정이다. 카카오 토큰은 토큰 정보 API의 app_id 일치로, 구글 ID 토큰은 JWKS 서명·iss·aud·exp로, Apple identity token은 Apple JWKS(RS256)의 서명·iss·aud(번들 ID)·exp로 확인한다. `DEMO`는 스토어 심사용이며 `credential`이 `PETGYEBU_DEMO_PASSWORD`와 일치하면 고정 ID `reviewer`로 들어온다(설정이 비면 503, 1~23자면 시작 실패). 앱인토스용 토스 로그인은 후속 결정이다. 앱 개발자 참고: 카카오는 SDK의 accessToken, 구글은 idToken을 보낸다. Android에서 idToken을 받으려면 webClientId가 필요하며 그 웹 클라이언트 ID도 PETGYEBU_GOOGLE_CLIENT_IDS에 포함해야 한다.

### 지출·예산

- 지출 응답은 생성·단건 조회·수정·목록의 각 `item`에서 공통으로 `id`, `amount`, `expenseDate`, `category`, `memo`를 반환한다. `memo`가 없으면 `null`이다. DB의 생성·수정 시각은 화면 응답에 넣지 않는다.
- 지출 금액은 1원 이상 1억 원(100,000,000) 이하의 원화 정수이며 날짜는 2000-01-01부터 `Asia/Seoul` 기준 오늘까지다. 생성에서 카테고리 생략·`null`은 `OTHER`, 메모 생략·빈칸·공백만 입력은 `null`이다. 메모는 최대 100자(코드 포인트)이며 NUL 문자는 400이다. 수정에서 생략한 필드는 유지하고 `memo: null`과 빈칸·공백만 있는 메모는 삭제한다. 금액·날짜·카테고리의 명시적 `null`은 400이다. 동일 날짜·금액·카테고리의 중복 기록은 허용한다.
- 예산 금액은 1원 이상 1억 원(100,000,000) 이하다. 예산은 2000-01부터 현재 월까지 PUT할 수 있다(과거 월 정정·새로 넣기 포함). 미래 월 예산은 저장하지 않고 삭제는 없다. `(user_id, budget_month)`의 단일 upsert로 동시 정상 PUT도 한 행만 유지한다. 경합을 이유로 앱에 재시도용 409를 주지 않는다.
- 지출 목록은 날짜 DESC, ID DESC로 정렬한다. `limit` 기본값은 20, 최대 50이다. 첫 요청에는 커서가 없고 마지막은 `nextCursor: null`이다. 커서는 발급된 사용자·월에서만 유효하며 형식 오류 또는 다른 월의 커서는 400 `INVALID_CURSOR`다. 월 변경이나 지출 변경 뒤 앱은 첫 페이지부터 다시 조회한다. `limit`이 1~50 밖이거나 숫자가 아니면 보정하지 않고 400 `INVALID_REQUEST`다. `{month}`가 `YYYY-MM` 형식이 아니거나 `Asia/Seoul` 기준 미래 월 또는 2000-01 이전이면 400 `INVALID_REQUEST`다.

### 월 계산과 통계

- 월 경계는 `Asia/Seoul`의 `[월 첫날, 다음 달 첫날)`이다. `spentAmount`는 사용자·월의 현재 지출 합계, `budgetBalanceAmount = budgetAmount - spentAmount`는 부호가 있는 잔액이다.
- 사용률은 `spentAmount / budgetAmount × 100`이다. API `usagePercent`는 소수 첫째 자리에서 버리고 펫 상태는 표시 전 실제 비율로 판정한다. 현재 월의 상태는 50% 미만 `STABLE`, 50% 이상 80% 미만 `CAUTION`, 80% 이상 100% 미만 `WARNING`, 100% 이상 `BUDGET_REACHED`다. 100% 초과도 같은 상태이며 잔액은 음수다.
- 통계 응답은 `month`, `budgetAmount`, `spentAmount`, `expenseCount`, `usagePercent`, `budgetBalanceAmount`, `categories`다. 각 카테고리는 `category`, `spentAmount`, `expenseCount`, `sharePercent`다. 지출이 있는 카테고리만 금액 내림차순으로 반환하고 동률은 고정 코드 순서다. 비중은 소수 첫째 자리 반올림이다.
- 지출이 없는 월은 합계 0·건수 0·빈 카테고리 배열이다. 예산 없는 월은 과거·현재 모두 200으로 `budgetAmount`, `usagePercent`, `budgetBalanceAmount`만 `null`이다. 지난달을 포함한 과거 월에는 펫을 반환하지 않는다.
- 지출이나 현재 월 예산이 바뀌면 홈·통계를 DB 원본 기준으로 다시 계산한다. 지출 날짜를 다른 월로 옮기면 이전 월과 새 월 모두 갱신한다. 월 합계 캐시는 정확한 DB 구현·성능 측정 뒤 별도 실험으로 다룬다.

### 공통 실패 응답

공통 실패 응답은 `code`, `message`를 가진다. 입력 오류에는 틀린 필드를 모두 `fields[]`로 더한다(필드 하나가 여러 번 나올 수 있고 순서는 보장하지 않는다). JSON 타입이 틀린 값은 그 필드의 `형식이 올바르지 않습니다.`, 읽을 수 없는 본문은 `fields` 없는 `요청 본문을 읽을 수 없습니다.`다. 본문 검증은 `month`·`category` 경로 검사·지출 존재 404·예산 존재 409보다 먼저다(`long expenseId` 경로 변수의 타입 오류는 본문보다 먼저 나온다). 잘못된 입력·커서는 400, 미인증·무효 토큰은 401, 없거나 다른 사용자의 지출 ID는 구분 없이 404 `EXPENSE_NOT_FOUND`다. 홈의 온보딩 미완료는 위의 409 코드다. 사용자별 지출 날짜의 월마다 지출은 최대 1,000건이며 넘으면 409 `MONTHLY_EXPENSE_LIMIT_EXCEEDED`다(같은 `Idempotency-Key` 재시도는 허용, 같은 월 안의 수정은 검사하지 않음). 없는 경로(인증 후)는 404 `NOT_FOUND`, 지원하지 않는 메서드는 405 `METHOD_NOT_ALLOWED`(`Allow` 헤더 포함), 지원하지 않는 Content-Type은 415 `UNSUPPORTED_MEDIA_TYPE`, 처리되지 않은 서버 오류는 500 `INTERNAL_ERROR`이며 내부 오류 내용은 응답에 넣지 않는다. 사용자 데이터 조회와 변경은 인증된 사용자 범위로 제한한다. 인증 오류 코드는 `INVALID_REQUEST`(400), `SOCIAL_LOGIN_FAILED`(401), `UNAUTHORIZED`(401), `SOCIAL_LOGIN_UNAVAILABLE`(503)이다.

## 4. 스프린트별 API 수와 데이터

| 스프린트 | 추가 동작 | 고유 경로 증가 | 대상 기능 | 스키마 작업 |
|---:|---:|---:|---|---|
| 0 | 5 | 4 | `F-M01` | 빈 DB에 3개 논리 테이블의 Flyway 기준선 생성 |
| 1 | 6 | 4 | `F-M02`, `F-M03` | `expenses` 사용·목록 인덱스 검증 |
| 2 | 3 | 2 | `F-M04`, `F-M06` | 월 예산 upsert·유일성 검증 |
| 3 | 1 | 1 | `F-M05` | 집계 쿼리와 날짜 범위 검증 |
| 후속 | 1 | 1 | `F-M07` | 기존 인덱스로 최대 약 6주 범위 행 조회, 마이그레이션 없음 |
| 후속 | 3 | 2 | `F-M08` | `V3`로 `category_goals`와 `UNIQUE(user_id, goal_month, category)` 추가 |
| 후속 | 1 | 1 | `F-M09` | 기존 `findDayAmounts`와 목록 쿼리를 재사용, 마이그레이션 없음. `date`는 기존 경로의 파라미터라 고유 경로는 1개만 늘어난다 |
| 후속 | 1 | 1 | `F-M10` | `photo_scan_usage`(사용자·서울 날짜별 호출 수) 추가. 사진·결과는 저장하지 않는다 |
| 후속 | 1 | 1 | `F-M10` | 사진 결과 묶음 저장(`POST /expenses/batch`). 항목별 멱등 키는 기존 `(user_id, idempotency_key)` 유니크 인덱스를 쓰며 마이그레이션 없음 |
| 후속 | 1 | 1 | `F-M03` | 지출 묶음 삭제(`POST /expenses/batch-delete`). 한 DELETE 문장(`user_id`·`id IN`), 마이그레이션 없음 |
| **합계** | **23** | **18** | `F-M01`~`F-M10` | **5개 논리 테이블** |

스프린트 수량은 구현 계획이며 코드에 해당 API가 이미 존재한다는 뜻이 아니다. 앱 화면의 정보 순서·빈 상태·과거 월 표시 규칙은 `03-user-flow.md`를 따른다.
