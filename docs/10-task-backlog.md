# 작업 백로그: Petgyebu 리뉴얼 MVP

- 갱신: 2026-10-11
- 기준: [리뉴얼 개발 기준](00-renewal-development-guide.md), [스프린트 계획](06-sprint-plan.md), [구현 맵](08-feature-implementation-map.md), [DB 설계](09-db-design.md)
- 범위: `petgyebu_backend_renewal` 백엔드와 별도 React Native 앱. 백엔드 `M-001`~`M-014`, 앱 `APP-001`~`APP-009`을 유지한다.
- 상태: 아래 체크는 **구현 작업**의 완료 여부다. 문서 수정이나 이전 제품의 완료 기록만으로 체크하지 않는다. 현재 코드와 앱의 구현·검증 증거가 없는 항목은 `[ ]`로 둔다.

## 공통 완료 기준

1. 작업에 해당하는 [기능 요구사항](02-requirements-features.md), [사용자 흐름](03-user-flow.md), API·DB 계약을 만족한다. 문서가 충돌하면 `00-renewal-development-guide.md`를 우선한다.
2. 백엔드 작업은 정상 응답, 입력 오류, 사용자별 접근, 서울 시간대 월 경계와 필요한 동시성 사례를 테스트한다. 스키마 변경은 빈 PostgreSQL의 Flyway 마이그레이션으로 검증한다. `./gradlew test --no-daemon`을 통과한다.
3. 앱 작업은 iOS·Android에서 필수 설정, 빈 상태, 로딩·재시도, 로그인 만료, 현재·과거 월 이동을 해당 범위에 맞춰 확인한다. 앱 저장소의 검증 결과를 기록한다.
4. 새 작업 브랜치는 `develop`에서 분기하고 검증한 PR을 `develop`에 반영한다. 완료 표시는 관련 PR 또는 재현 가능한 검증 증거를 남긴 뒤 갱신한다. 앱과 백엔드가 한 흐름을 이루면 서로의 작업을 연결한다.

## Sprint 0 — 기반·계정·세션

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-001` | **백엔드 기반 확인.** 현재 Java 25·Spring Boot 4.1.1·Gradle·Spring MVC·Spring Data JDBC·PostgreSQL·Flyway 구성과 `application.yaml`을 `05-infra-stack.md`와 대조하고 기본 테스트 통과를 기록한다. | — | [x] |
| `APP-001` | **앱 기반 생성.** 별도 React Native 앱 프로젝트에서 iOS·Android 기본 실행과 백엔드 API 주소 설정을 확인한다. 앱 작업의 PR·검증은 앱 저장소에 기록한다. | — | [x] |
| `M-002` | **세 테이블 Flyway 기준선.** 빈 PostgreSQL에 `users`, `expenses`, `monthly_budgets`를 만들고 확정된 필드, NOT NULL·FK·두 UNIQUE·지출 목록 인덱스를 검증한다. DB `CHECK`와 `ON DELETE CASCADE`, 이전 제품 마이그레이션은 넣지 않는다. | `M-001` | [x] |
| `M-003` | **카카오·구글 로그인과 세션.** `(provider, provider_user_id)`로 계정을 식별한다. 자체 액세스·리프레시 토큰을 발급하고 15분·마지막 사용 후 30일 만료, 갱신 시 토큰 교체, 한 활성 로그인, 로그아웃을 검증한다. 이전 액세스·리프레시 토큰과 잘못된 인증은 거부하고 `last_login_time`·세션 ID·토큰 해시·만료를 확인한다. 로그인 credential은 카카오 SDK 액세스 토큰·구글 ID 토큰·Apple identity token이며(Apple 로그인·재인증 탈퇴는 F-M01로 추가, 실제 Apple 확인은 Developer Program 승인 뒤. 스토어 심사용 `demo` 로그인(비밀번호 일치 시 고정 사용자 `reviewer`)도 F-M01로 추가), 앱인토스용 토스 로그인은 후속 작업이다. | `M-002` | [x] |
| `M-004` | **내 정보·탈퇴.** 선택 전 `petType: null`인 내 정보를 반환한다. 탈퇴는 지출 → 예산 → 사용자 순으로 한 트랜잭션에서 삭제한다(`M-013`에서 예산 다음에 카테고리 목표가 추가됐다). 탈퇴 뒤 토큰은 거부되고 삭제 중 실패하면 모든 행이 롤백된다. | `M-003` | [x] |
| `APP-002` | **로그인·계정 화면.** 카카오·구글 로그인, 앱 재시작 후 로그인 유지, 토큰 갱신·만료 안내, 새 로그인으로 이전 세션 종료, 내 정보, 로그아웃·탈퇴 확인을 iOS·Android에서 검증한다. | `APP-001`, `M-003`, `M-004` | [x] |

> `M-001` 검증 기록 (2026-10-11): `build.gradle`의 Java 25·Spring Boot 4.1.1·Gradle Wrapper 9.7.1, Spring Web MVC·Data JDBC·PostgreSQL·Flyway·Testcontainers 의존성과 `application.yaml`의 앱 이름을 `05-infra-stack.md`와 대조했다. 로컬 Java 25.0.4.1·Docker 28.5.1에서 `./gradlew test --no-daemon --rerun-tasks` 통과(테스트 1개, 실패 0개). 현재 설정 파일은 앱 이름만 담고 있으며 DB 접속은 테스트의 `@ServiceConnection`으로 제공한다. 운영 DB·토큰·소셜 비밀값 설정은 해당 기능·배포 작업에서 환경 변수로 연결한다.

> `M-002` 검증 기록 (2026-10-13): `V1__baseline.sql`이 빈 PostgreSQL 16(Testcontainers)에 `users`, `expenses`, `monthly_budgets`만 만든다. `FlywayBaselineSchemaTests`로 컬럼 타입(VARCHAR 길이 포함)·NULL 허용, 복합 `UNIQUE(provider, provider_user_id)`·`UNIQUE(user_id, budget_month)`(같은 공급자의 다른 ID, 다른 사용자의 같은 월은 허용), 없는 사용자 FK 거부, 사용자 삭제 시 CASCADE 없음, DB `CHECK` 없음, 중복 지출 허용, `(user_id, expense_date DESC, id DESC)` 인덱스를 검증했다. `./gradlew test --no-daemon` 통과(테스트 10개, 실패 0개).

> `M-003` 진행 기록 (2026-10-13): 로그인·갱신·로그아웃 API, HS256 액세스 토큰(15분, 세션 ID 포함), 해시 저장 리프레시 토큰(마지막 사용 후 30일, 갱신 시 교체), 한 활성 로그인, Bearer 인증 필터와 공통 오류 응답을 구현했다. 공급자 확인은 `SocialIdentityVerifier` 뒤에 있으며 운영 구현은 연동 전까지 `503 SOCIAL_LOGIN_UNAVAILABLE`을 반환한다. 테스트는 가짜 verifier로 검증했다. `./gradlew test --no-daemon` 통과(테스트 42개, 실패 0개). 실제 카카오·구글 연동 전이므로 완료 표시하지 않는다.

> `M-003` 후속 기록 (2026-10-16): 운영 확인기를 카카오 토큰 정보 API(app_id 일치)·구글 JWKS 검증으로 교체하고 공급자 확인을 로그인 DB 트랜잭션 밖으로 옮겼다. 가짜 공급자 서버로 정상·토큰 오류(401)·공급자 장애(503)·설정 누락(503)을 검증했다. 실제 개발자 콘솔 키로 앱에서 확인하는 일은 M-010에 남아 있어 완료 표시하지 않는다.

> `M-003` 검증 기록 (2026-10-25): 앱 `.env.local`의 카카오 앱 ID·구글 client ID를 환경 변수로 넣은 `bootRun`(실제 확인기)과 iOS 27.0 시뮬레이터의 개발용 앱으로 확인했다. 가짜 credential(`ok:<id>`)은 두 공급자 모두 401로 거부됐다. 실제 카카오 로그인으로 `users`에 `KAKAO` 행이 생기고, 다시 로그인하면 `last_login_time`이 갱신되며 활성 세션 ID·리프레시 토큰 해시(64자)·마지막 로그인 후 30일 만료가 저장됐다. 로그아웃 뒤 구글 로그인으로 새 계정을 만들고 탈퇴까지 앱에서 진행했다. 탈퇴 뒤에는 GOOGLE 행과 고아 지출·예산 행이 0건이었다. 행이 남지 않아 구글 계정 생성은 `users` ID 시퀀스 소비로만 간접 확인했다. 검증 중 서버 오류·경고 로그는 없었다. 실제 키 확인을 마쳤으므로 완료 표시한다. Android 확인은 `APP-002`·`M-010`에 남는다.

> `M-004` 검증 기록 (2026-10-14): `GET /api/v1/users/me`가 `{id, provider, petType}`를 반환한다(`provider`는 저장값 `KAKAO`·`GOOGLE`, 선택 전 `petType: null`). `DELETE /api/v1/users/me`는 지출 → 월 예산 → 사용자 순의 명시적 DELETE를 한 트랜잭션에서 실행하고 204를 반환한다. `UserApiTests`로 미인증 401, 다른 사용자 행 보존, 탈퇴 뒤 액세스·리프레시 토큰 401, 사용자 삭제 단계를 PostgreSQL 트리거로 실패시켰을 때 지출·예산·사용자 행 전체 롤백을 검증했다. 실제 카카오·구글 연동 전이므로 `M-003`과 같은 가짜 verifier로 로그인한 상태에서 검증했다. `./gradlew test --no-daemon` 통과(테스트 48개, 실패 0개). 후속(2026-10-14): 탈퇴와 겹친 쓰기의 FK 위반 처리(쓰기 401, 탈퇴 삭제 최대 3회 재시도)를 추가하고 `UserApiTests`·`ExpenseApiTests`·`BudgetApiTests`·`DbErrorsTests`로 검증했다.

## Sprint 1 — 펫 선택·수동 지출

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-005` | **지출 API와 커서 목록.** 생성·월 목록·단건 조회·부분 수정·삭제를 구현한다. 양의 원화 정수, 서울 시간 기준 오늘·과거 날짜, 생성의 `OTHER` 기본값, 메모 100자와 `memo: null` 삭제를 검증한다. 다른 사용자의 지출 ID는 404, 명시적 필수값 `null`·미래 날짜는 400이다. 중복 입력을 허용한다. 목록은 날짜·ID 역순, 기본 20·최대 50건, `items`·`nextCursor`이고 잘못된·다른 월 커서는 `INVALID_CURSOR`다. | `M-002`, `M-003` | [x] |
| `M-006` | **펫 선택·변경.** `CAT`·`DOG` 한 종류를 `users.pet_type`에 저장하고 선택 전 `null`을 허용한다. 변경해도 지출·예산은 그대로다. 별도 펫 테이블, 성장·레벨 계산은 만들지 않는다. | `M-003` | [x] |
| `APP-003` | **펫·지출 화면.** 펫 선택·변경, 지출 입력·월 목록·단건 수정·삭제 확인을 연결한다. 날짜 기본값은 오늘이고 메모가 없으면 카테고리가 목록 제목이다. 빈 목록, 첫·추가 로딩, 재시도·마지막 페이지를 구분한다. 월 변경·지출 변경 때 커서를 버리고, 날짜 수정 뒤 새 날짜의 월 목록으로 이동한다. | `APP-002`, `M-005`, `M-006` | [x] |

> `M-005` 검증 기록 (2026-10-14): `POST /api/v1/expenses`(201), `GET /api/v1/months/{month}/expenses`(`{items, nextCursor}`), `GET`·`PATCH /api/v1/expenses/{expenseId}`(200), `DELETE`(204)를 구현했다. 응답 항목은 `{id, amount, expenseDate, category, memo}`다. `ExpenseApiTests`로 1원 이상 정수 금액, 서울 기준 오늘·과거 날짜(UTC 전날인 서울 00:30 포함), 생성의 `OTHER` 기본값, 메모 생략·공백 → `null`, 메모 100자(코드 포인트) 경계, `PATCH`의 생략 유지·`memo: null` 삭제·필수 필드 명시적 `null` 400·월 이동, 중복 허용, 다른 사용자·없는 지출 ID의 같은 404 `EXPENSE_NOT_FOUND`, 미인증 401을 검증했다. 목록은 같은 날짜 동률을 포함한 날짜·ID 역순 다중 페이지, 정확히 `limit`만큼 남은 마지막 페이지의 `nextCursor: null`, 기본 20·최대 50(0·51·숫자 아님은 400), 빈·과거 월, 형식 오류·서울 기준 미래 월 400, 서울 월말 경계, 다른 사용자 행 미노출, 형식 오류·다른 사용자·다른 월 커서의 400 `INVALID_CURSOR`를 검증했다. 실제 카카오·구글 연동 전이므로 `M-004`와 같은 가짜 verifier로 로그인한 상태에서 검증했다. QA 후속으로 금액 1억 원 이하, 지출 날짜 2000-01-01 이후·조회 월 2000-01 이후, 메모 NUL 문자 400(기존 500), 커서 날짜가 경로 월 밖이면 `INVALID_CURSOR`(기존 극단 날짜 500)를 추가 검증했고 `PATCH`의 서울 기준 미래 날짜 거부도 확인했다. 알려진 제약(당시): 같은 지출의 동시 `PATCH`는 잠금 없이 마지막 쓰기가 이긴다(사용자 결정으로 수용). `./gradlew cleanTest test --no-daemon` 통과(테스트 82개, 실패 0개). 이후 변경: #53에서 `PATCH` 대상 행을 `SELECT … FOR UPDATE`로 잠가 다른 필드 변경의 유실을 막았고, 2026-11-07에 잠금과 `@Transactional`을 없애고 보낸 열만 바꾸는 `UPDATE … RETURNING` 한 문장으로 바꿨다. 같은 필드의 동시 수정만 나중 커밋이 남는다. `concurrentPatchDoesNotOverwriteCommittedChange`가 행과 응답을 함께 고정한다.

> `M-006` 검증 기록 (2026-10-14): `PUT /api/v1/users/me/pet`이 `users.pet_type`만 갱신하고 `GET /api/v1/users/me`와 같은 `{id, provider, petType}`를 200으로 반환한다. `UserApiTests`로 `CAT` 선택 뒤 내 정보 반영, `CAT` → `DOG` 변경, 응답 필드 3개, 다른 사용자의 `pet_type` 유지, 변경한 사용자의 지출·예산 행 내용 불변, 생략·`null`·`"cat"`·`"BIRD"`·빈 문자열·숫자·배열 `petType`의 400 `INVALID_REQUEST`(`petType`)와 기존 값 유지, 객체가 아닌·읽을 수 없는 본문 400, 미인증 401, 사용자 행이 사라진 경우 401 `UNAUTHORIZED`를 검증했다. 실제 카카오·구글 연동 전이므로 `M-004`와 같은 가짜 verifier로 로그인한 상태에서 검증했다. `./gradlew cleanTest test --no-daemon` 통과(테스트 87개, 실패 0개).

## Sprint 2 — 필수 예산·현재 홈

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-007` | **월 예산 조회·PUT.** 금액은 1원 이상 1억 원 이하다. 현재 월만 설정·변경하고 과거는 조회만, 미래는 저장하지 않는다(MVP 기준. 과거 월 PUT은 `M-012`로 대체). 미설정 월은 `{month, amount: null}`이다. 같은 사용자·월의 동시 정상 PUT은 단일 upsert로 한 행을 유지하고 생성·변경 모두 200을 반환한다. | `M-002`, `M-003` | [x] |
| `M-008` | **공통 월 합계·현재 홈.** 사용자·월 지출 합계로 잔액의 부호와 사용률을 계산한다. 사용률은 소수 첫째 자리 버림, 상태는 실제 비율의 50%·80%·100% 경계로 판정한다. 0건은 `STABLE`, 100% 초과는 `BUDGET_REACHED`와 음수 잔액이다. 펫·현재 예산이 없으면 409 `PET_REQUIRED`·`BUDGET_REQUIRED`이고 둘 다 없으면 펫을 먼저 안내한다. 홈은 현재 월 전용이다. | `M-005`, `M-006`, `M-007` | [x] |
| `APP-004` | **필수 온보딩·홈.** 로그인 → 펫 → 현재 월 예산 → 홈을 강제한다. 새 달에는 직전 예산을 제안만 하고 저장 확인 전에는 행을 만들지 않는다. 홈은 펫 상태 → 예산 잔액·사용률 → 지출 기록 순서다. 안정·주의·경고·예산 도달의 표정과 남은·초과 금액을 구분하고 직접 기록한 지출 기준 문구를 보인다. 예산·지출 변경 뒤 현재 월 상태가 갱신된다. | `APP-003`, `M-007`, `M-008` | [x] |

> `M-007` 검증 기록 (2026-10-14): `GET /api/v1/months/{month}/budget`이 `{month, amount}`(미설정이면 `amount: null`)를, `PUT`이 `{amount}`를 받아 생성·변경 모두 200 `{month, amount}`를 반환한다. `budget_month`는 해당 월 1일로 저장하고, 저장은 `INSERT … ON CONFLICT (user_id, budget_month) DO UPDATE` 단일 upsert이며 시각은 주입된 `Clock`을 쓴다. `{month}` 해석은 지출 목록과 공유한다(`common/Months`). `BudgetApiTests`로 미설정 현재·과거 월 `null`, 저장된 과거 예산 조회, 생성 뒤 변경의 같은 행·금액 교체·`created_at` 유지·`updated_at` 갱신, 과거·미래 월 PUT 400(`month`)과 행 미생성, 형식 오류·1999-12·서울 기준 미래 월 GET/PUT 400, 서울 월말 경계(서울 11/01 00:30에 11월 PUT 허용·10월 PUT 400), 금액 1·1억 허용과 0·-1·100,000,001·1.5·`"1000"`·`null`·`true`·생략·long 초과 400(`amount`)과 기존 값 유지, 객체가 아닌·읽을 수 없는 본문 400, 다른 사용자 예산 미노출·미변경, 같은 사용자·월에 10개 스레드 동시 PUT이 모두 성공하고 제출한 금액 중 하나로 한 행만 남음, 미인증 401을 검증했다. 서버는 직전 달 예산을 이월하거나 자동 생성하지 않는다. 실제 카카오·구글 연동 전이므로 `M-004`와 같은 가짜 verifier로 로그인한 상태에서 검증했다. `./gradlew cleanTest test --no-daemon` 통과(테스트 100개, 실패 0개).

> `M-008` 검증 기록 (2026-10-14): `GET /api/v1/home`이 서울 기준 현재 월의 `{month, petType, petState, budgetAmount, spentAmount, usagePercent, budgetBalanceAmount}`를 200으로 반환한다. `spentAmount`는 `expenses`의 사용자·`[월 첫날, 다음 달 첫날)` 범위를 `COALESCE(SUM(amount), 0)` 명시적 쿼리(`ExpenseRepository.sumAmount`)로 매번 계산하고, 잔액·사용률·상태는 `budget/BudgetUsage`가 `BigDecimal`로 정확히 계산한다(`M-009`가 같은 쿼리·계산을 재사용). `usagePercent`는 소수 첫째 자리 버림 숫자(예: `49.9`, `50.0`), 상태는 버림 전 비율로 판정한다. 캐시·저장 집계는 두지 않았다. `HomeApiTests`로 예산 100,000원에 지출 0·30,000 `STABLE`, 50,000 `CAUTION`, 80,000 `WARNING`, 100,000·110,000 `BUDGET_REACHED`와 110,000의 잔액 -10,000, 예산 10,000원에 4,999(49.9·`STABLE`)·5,000·7,999(79.9·`CAUTION`)·8,000·9,999(99.9·`WARNING`)·10,000, 299,999/600,000의 49.9·`STABLE`, 0건 0.0·`STABLE`, 예산 1억에 합계 2,533,333,333원의 2533.3·음수 잔액(오버플로 없음), 펫 없음 409 `PET_REQUIRED`·현재 예산 없음 409 `BUDGET_REQUIRED`·둘 다 없음 `PET_REQUIRED`·과거 월 예산만 있음 `BUDGET_REQUIRED`·새 달 예산 미설정 `BUDGET_REQUIRED`, 서울 월 경계(전월 말일 지출 제외, 서울 11/01 00:30에 홈 월 11월·11월 예산 사용), 다른 사용자의 지출·예산 미반영, 지출 생성·금액 수정·다른 월로 날짜 이동과 복귀·삭제, 예산 PUT, 펫 변경 뒤 홈 재계산, 미인증 401, 사라진 사용자 행 401을 검증했다. 실제 카카오·구글 연동 전이므로 `M-004`와 같은 가짜 verifier로 로그인한 상태에서 검증했다. `./gradlew cleanTest test --no-daemon` 통과(테스트 117개, 실패 0개).

> 2026-10-27 후속: 월 합계·카테고리 집계를 `MonthlySpending`으로 옮김(`ExpenseRepository.findAmounts` 행 조회), 통계 트랜잭션은 기존 REPEATABLE READ 대신 READ COMMITTED 읽기 전용. 측정: `perf/results/2026-10-27-monthly-spending.md`

## Sprint 3 — 상세 통계·통합 검증

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-009` | **현재·과거 월 통계.** `M-008`과 같은 월 합계를 사용한다. 총액·건수와 지출이 있는 카테고리의 금액·건수·비중을 제공한다. 카테고리는 금액 내림차순·동률 고정 코드 순서, 비중은 소수 첫째 자리 반올림이다. 빈 월은 0원·0건·빈 배열, 예산 없는 과거 월은 예산 관련 필드만 `null`이며 펫 필드는 없다. 날짜 이동 전후 두 월이 갱신된다. | `M-005`, `M-007`, `M-008` | [x] |
| `APP-005` | **월별 상세 화면.** 월 선택 → 총액·건수 → 카테고리별 금액·비중 → 전체 지출 내역 순서로 구성한다. 카테고리는 일반 스크롤, 목록은 무한 스크롤이다. 현재·과거의 빈 월을 선택할 수 있고 미래 월은 제외한다. 지난달을 포함한 과거 월에는 펫이 없으며 과거 지출은 수정·삭제할 수 있다. 예산 없는 과거 월은 숫자 통계를 유지한다. | `APP-004`, `M-009` | [x] |
| `M-010` | **MVP 통합·출시 후보 검증.** iOS·Android에서 로그인 → 펫 → 예산 → 홈 → 지출 → 상세 통계 → 로그아웃·탈퇴를 확인한다. 15개 API 동작·11개 경로·세 테이블, 사용자별 접근, 50%·80%·100% 경계, 과거 월 숫자 표시, 지출·예산 수정 뒤 정합성, 탈퇴 롤백을 검증한다. 제외 기능이 배포 대상에 없고 백엔드·앱 결과가 연결된 뒤 출시 후보로 올린다. | `APP-005`, `M-004`, `M-008`, `M-009` | [x] |

> `M-009` 검증 기록 (2026-10-14): `GET /api/v1/months/{month}/stats`가 `{month, budgetAmount, spentAmount, expenseCount, usagePercent, budgetBalanceAmount, categories[{category, spentAmount, expenseCount, sharePercent}]}`를 200으로 반환하며 현재 월에도 펫 필드는 없다. `{month}`는 `Months.parsePastOrCurrent`로 지출 목록·예산 GET과 같이 검증한다. `spentAmount`는 홈과 같은 `ExpenseRepository.sumAmount`, 카테고리별 금액·건수는 같은 사용자·`[월 첫날, 다음 달 첫날)` 범위의 `GROUP BY category` 명시적 쿼리(`sumByCategory`)로 계산하고 `expenseCount`는 그 건수의 합이다. 두 쿼리는 `REPEATABLE READ` 읽기 전용 트랜잭션에서 같은 스냅숏을 본다. 정렬은 금액 내림차순·동률 `Category` 선언 순서, `sharePercent`는 `BigDecimal` 소수 첫째 자리 `HALF_UP`이며 합계를 보정하지 않는다. 예산 값은 그 달 예산이 있을 때만 `BudgetUsage`로 계산하고, 없으면 과거·현재 월 모두 세 값만 `null`이다(사용자 결정: 현재 월도 409 아님). 캐시·저장 집계는 두지 않았다. `StatsApiTests`로 현재·과거 월 응답 필드 집합(펫 없음), 예산 있는 과거 월·예산 없는 과거·현재 월, 빈 현재·과거 월(0원·0건·빈 배열), 금액 동률의 코드 순서, 비중 33.3/66.7·12.5/87.5·6.25→6.3(합계 100.1)·33.3×3(99.9)·0.05→0.1, 25억 원대 합계, 현재 월 값이 홈의 `budgetAmount`·`spentAmount`·`usagePercent`·`budgetBalanceAmount`와 일치, 서울 월 경계(말일·1일 귀속, 서울 11/01 00:30에 11월 조회 가능), `PATCH` 날짜 월 이동·카테고리 변경·삭제 뒤 두 월 재계산, 다른 사용자 지출·예산 제외, 잘못된 월 400, 미인증 401을 검증했다. 실제 카카오·구글 연동 전이므로 `M-004`와 같은 가짜 verifier로 로그인한 상태에서 검증했다. `./gradlew cleanTest test --no-daemon` 통과(테스트 133개, 실패 0개).

> 2026-10-27 후속: 월 합계·카테고리 집계를 `MonthlySpending`으로 옮김(`ExpenseRepository.findAmounts` 행 조회), 통계 트랜잭션은 기존 REPEATABLE READ 대신 READ COMMITTED 읽기 전용. 측정: `perf/results/2026-10-27-monthly-spending.md`

> `M-010` 진행 기록 (2026-10-25, iOS): 백엔드 `./gradlew test --no-daemon` 통과(테스트 192개, 실패 0개). `bootTestRun`과 iPhone 18 Pro / iOS 27.0 시뮬레이터에서 앱 저장소의 Maestro 시나리오 24개(온보딩·홈 상태 0·49.9·50·80·100·103.3%·지출 기록·수정·삭제·수정 중 삭제·25건 페이징·월별 통계·과거 월 이동·설정·로그아웃·세션 끊김·탈퇴·서버 중지·응답 없음·같은 Idempotency-Key 재시도 1건)를 계정별 준비 상태에서 실행해 모두 통과했다. 검증 중 발견한 앱 문제(숫자 키패드가 저장 버튼을 가림, 금액 입력 직후 카테고리 선택 유실)는 앱 저장소 PR #23·#24로 고쳤다. `move-month.yaml`은 두 번째 메모 탭 전에 키패드를 닫는 한 줄을 넣은 사본으로 통과했다. 실제 카카오·구글 로그인은 `M-003` 기록을 따른다. Android는 확인하지 않았으므로 완료 표시하지 않는다.

> `M-010`·`APP-001`~`APP-005` 검증 기록 (2026-10-26, Android·iOS): 근거는 앱 PR #25·#26·#27(출시 v0.1.0)이다.
> - **E2E:** `bootTestRun`에 연결한 Pixel 8 에뮬레이터(Android 16, API 36)와 iPhone 18 Pro / iOS 27.0 시뮬레이터에서 앱 PR #27 기준 Maestro 32개 시나리오(시나리오 파일 24개, `subflows` 제외, 새 계정 10개 그룹)가 두 플랫폼 모두 통과했다. iOS 실행은 Android 전용 날짜 시간대 수정 전 커밋에서 했다. 같은 Idempotency-Key 재시도는 DB에 지출 1건만 남겼다.
> - **화면별 대응:** `APP-002` 로그아웃·탈퇴·재실행 유지·다른 곳 로그인으로 세션 종료(`settings/*`, `onboarding/relaunch-*`)와 Jest의 401 뒤 토큰 갱신·갱신 거부 시 세션 종료(`api-client-test`, `session-provider-test`). `APP-003` `expenses/*`. `APP-004` `onboarding/*`, `home/*`. `APP-005` `stats/monthly-stats`(지난달·빈 달·예산 미설정·초과), `stats/move-month`(과거 지출 수정과 월 이동), Jest 미래 월 제외(`month-test`, `month-expenses-screen-test`).
> - **Android에서 고친 문제(앱 PR #25):** 지출 화면 진입 시 날짜 대화상자가 바로 열림, 키보드가 저장 버튼·메모 칸을 가림, UTC-3 서쪽 기기 시간대에서 날짜가 하루 밀림.
> - **실제 로그인:** 실제 확인기를 쓰는 `bootRun`과 Default 카카오 네이티브 앱 키로 빌드한 개발 빌드에서, Android는 카카오(기존 회원)·구글(신규 가입 → 펫 → 예산 → 홈)과 카카오 로그인 창 닫기 시 취소 처리를, iOS는 두 공급자 모두 같은 회원으로 홈 진입을 확인했다(앱 PR #26·#27).
> - **백엔드:** `./gradlew test --no-daemon` 통과(테스트 192개, 실패 0개). 15개 API·사용자별 접근·50%·80%·100% 경계·탈퇴 롤백은 `M-003`~`M-009` 검증 기록의 테스트가 확인한다. 배포 의존성은 Web MVC·Data JDBC·Flyway·Security(OAuth2 리소스 서버)·Validation·PostgreSQL 드라이버뿐이고 패키지는 `auth`·`user`·`expense`·`budget`·`home`·`stats`·`common`으로, 계좌·배치·푸시·보상 등 제외 기능이 없다. 백엔드·앱 모두 0.1.0으로 `main`에 반영했다(백엔드 PR #31, 앱 PR #27).
> - **확인하지 않은 것:** 실기기, VoiceOver·TalkBack, 운영 백엔드, 카카오 동의 화면 취소·구글 계정 선택 창 닫기. 출시 서명 키의 SHA-1·키 해시 등록, 구글 OAuth 동의 화면 게시, 카카오 운영 설정은 출시 준비에서 한다.

## 후속 — 소비 인사이트

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-011` | **소비 인사이트 API.** `GET /api/v1/insights`가 서울 기준 오늘의 카테고리별 이번 주·지난주 같은 요일 범위 비교(`weekly`)와 현재 월 예산 소진 예측(`forecast`)을 반환한다. 펫·예산이 없어도 200이고 인증 실패만 401이다. 예측은 `00` 8절의 판정 순서(1~3일차 숨김 포함)를 따른다. 기능 `F-M07`. | `M-008`, `M-009` | [x] |
| `APP-006` | **인사이트 화면.** 카테고리별 이번 주·지난주 비교와 예산 소진 예측을 보여준다. 1~3일차 숨김 상태 표시 등은 API 상태값을 따른다. | `M-011` | [x] |

> `M-011` 검증 기록 (2026-10-27): `GET /api/v1/insights`를 `insight` 패키지로 구현했다. `ExpenseRepository.findDayAmounts`가 사용자의 `[min(현재 월 1일, 지난주 월요일), 오늘]` 범위 `(expense_date, category, amount)` 행만 조회하고, `WeeklyComparison`·`BudgetForecast`가 DB 없이 비교·예측을 계산하며 `InsightService`는 조회·조합만 한다. 시간은 주입된 `Clock`과 `Asia/Seoul`이다. `WeeklyComparisonTests`(7개)로 주 범위와 카테고리 비교·정렬·변화 0 카테고리·큰 합계를, `BudgetForecastTests`(11개)로 예측 표의 각 행·3일차/4일차·마지막 날 소진·`spent == budget`·큰 합계·윤년/평년 2월을, `InsightApiTests`(6개)로 응답 필드, 다른 사용자 지출 제외, 예산 없음 `NO_BUDGET`, 펫 없이 200, 미인증 401, 서울 경계를 검증했다. 기존 15개 API와 스키마는 바꾸지 않았다. `./gradlew cleanTest test --no-daemon` 통과(테스트 224개, 실패 0개).

> `APP-006` 검증 기록 (2026-10-28 iOS, 2026-11-02 Android): 근거는 앱 PR #28이다. 홈의 "이번 주 돌아보기" 링크로 여는 인사이트 화면에 예산 예측 카드(상태별 문구), 이번 주 요약 문장, 카테고리별 이번 주·지난주 막대와 변화량, 빈 상태를 표시한다. 서버의 정렬·금액을 그대로 쓰고 앱에서 다시 계산하지 않는다. 백엔드 develop `52aa2b0`(M-011)의 `bootTestRun`에서 `NO_BUDGET`, 지출 0건 `WITHIN_BUDGET`, `WITHIN_BUDGET`, `WILL_EXHAUST`, `BUDGET_REACHED`, 줄어든 지출만 있는 경우, 401 응답이 계약과 일치했고 백엔드 계약 변경은 없다. `TOO_EARLY`는 1~3일에만 나와 실제 응답 대신 Jest로 문구를 확인했다. iPhone 18 Pro / iOS 27.0 시뮬레이터에서 Maestro `onboarding/first-login`과 새 `insights/weekly-insights`(빈 상태 → 카페 기록 → 요약·변화·예측 확인)가 통과했고, 앱 `lint`·`typecheck`·Jest(402개)가 통과했다. Android와 다른 홈 시나리오 재실행은 확인하지 않았다. 2026-11-02 Android 추가 확인: Pixel 8 에뮬레이터(Android, AVD `petgyebu`)에서 앱 develop `3485099`와 백엔드 `bootTestRun`으로 새 계정(회원 탈퇴 후 재가입 → `first-login`)에서 Maestro `insights/weekly-insights`가 통과했다.

## 후속 — 과거 월 예산 정정

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-012` | **과거 월 예산 설정·변경.** `PUT /api/v1/months/{month}/budget`가 GET과 같이 2000-01부터 서울 기준 현재 월까지 받는다. 잘못 넣은 과거 예산을 고치고 예산이 없던 과거 월에 새로 넣을 수 있다. 미래 월·형식 오류는 400 `month`, 금액 규칙·단일 upsert·200 응답은 그대로이고 삭제는 없다. 과거 예산은 그 달 통계에만 반영되며 홈·펫·인사이트는 현재 월 예산만 쓴다. 기능 `F-M04`. | `M-007` | [x] |
| `APP-007` | **과거 월 예산 입력·수정 화면.** 월별 상세에서 과거 월 예산을 넣거나 고칠 수 있다. 저장 뒤 그 달 통계의 예산·사용률·잔액이 갱신되고 과거 월에는 펫을 보이지 않는다. | `M-012`, `APP-005` | [x] |

> `M-012` 검증 기록 (2026-10-28): `BudgetService.put`에서 현재 월 검사를 없애 PUT이 GET과 같은 `Months.parsePastOrCurrent`(2000-01~서울 현재 월)만 따른다. 월 검사가 본문보다 먼저인 순서와 단일 upsert는 그대로다. `BudgetApiTests`로 과거 월(2026-09, 2000-01) 생성과 같은 행 id를 유지한 교체, 과거 예산이 그 달 통계의 예산·사용률·잔액에 반영됨, 과거 예산만 있으면 현재 월 예산은 없고 홈 409 `BUDGET_REQUIRED`·인사이트 `NO_BUDGET`, 미래 월 PUT 400(`month`)과 행 미생성, 서울 월 경계(11/01 00:30에 10월은 과거 월로 정정 가능)를 검증했다. API 경로·스키마는 바꾸지 않았다. `./gradlew cleanTest test --no-daemon` 통과(테스트 226개, 실패 0개).

> `APP-007` 검증 기록 (2026-10-29 iOS, 2026-11-02 Android): 근거는 앱 PR #29다. 월별 통계 요약 카드 아래 예산 줄("고치기"/"미설정 · 넣기")에서 예산 화면으로 가서 그 달 예산을 넣거나 고친다. 과거 월 예산을 바꿔도 홈·펫은 바뀌지 않는다. 백엔드 develop `76f6a4d`의 `bootTestRun`에서 과거 월 예산 PUT과 미래 월 400이 계약과 일치했고 백엔드 계약 변경은 없다. iPhone 18 Pro / iOS 27.0 시뮬레이터에서 Maestro `goals/past-month-budget`(이전 달 → 예산 넣기 → 사용률·남은 예산 확인)와 기존 `stats/monthly-stats`·`stats/move-month`·`expenses/edit-and-delete`가 통과했고, 앱 `lint`·`typecheck`·Jest(476개)가 통과했다. 앱 PR #30에서 홈 하단 링크 배치를 바꾼 뒤 `goals/past-month-budget`를 다시 돌려 통과했다. Android와 실기기는 확인하지 않았다. 2026-11-02 Android 추가 확인: Pixel 8 에뮬레이터(Android, AVD `petgyebu`)에서 앱 develop `3485099`와 백엔드 `bootTestRun`으로 새 계정에서 Maestro `goals/past-month-budget`이 통과했다.

## 후속 — 카테고리 목표

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-013` | **카테고리 목표 API와 지출 목록 카테고리 필터.** `V3`로 `category_goals`(`UNIQUE(user_id, goal_month, category)`)를 추가한다. `GET /api/v1/months/{month}/category-goals`는 `month, budgetAmount, goalTotalAmount, goalsExceedBudget, goals`를, `PUT …/{category}`는 `{amount}`로 생성·변경해 200 `{month, category, amount}`를, `DELETE …/{category}`는 204(없어도 204)를 반환한다. 목표 합이 월 예산을 넘으면 409 `CATEGORY_GOALS_EXCEED_BUDGET`, 예산이 없으면 409 `BUDGET_REQUIRED`다. PUT은 예산 행을 잠그지 않고 검사하므로 동시 PUT이 함께 통과하면 합이 예산을 넘을 수 있다(2026-11-04 변경). 예산을 목표 합보다 낮추는 것은 허용하고 GET이 `goalsExceedBudget: true`를 낸다. `GET /api/v1/months/{month}/expenses?category=`는 한 카테고리만 같은 정렬·커서로 돌려준다(검증 순서 month → limit → category → cursor). 탈퇴는 지출 → 예산 → 카테고리 목표 → 사용자 순이다. 기능 `F-M08`, `F-M03`. | `M-007`, `M-005` | [x] |
| `APP-008` | **카테고리 목표 화면.** 목표 설정·변경·삭제, 사용 현황(쓴 금액·남은 금액·사용률), 목표 합이 예산을 넘는 상태의 초과 안내, 카테고리별 지출 목록을 보여준다. | `M-013`, `APP-005` | [x] |

> `M-013` 검증 기록 (2026-10-28): `goal` 패키지로 구현했다. `CategoryGoalRepository`는 행 조회·upsert·삭제와 탈퇴용 `deleteAllOfUser`만 맡고, 합계·잔액·사용률·`goalsExceedBudget`은 DB 없이 `CategoryGoals`가 계산한다. 목표 PUT은 `MonthlyBudgetRepository`의 `FOR UPDATE` 잠금 조회로 예산 행을 먼저 잠근 뒤 한도를 검사한다. 탈퇴는 이 잠금과 반대 순서로 잠그지 않도록 지출 → 월 예산 → 카테고리 목표 → 사용자 순으로 지운다. 지출 목록은 `findFirstPageInCategory`·`findPageAfterInCategory`를 더했고 기존 인덱스를 그대로 쓴다. 테스트: `CategoryGoalsTests` 6개(선언 순서, 초과 시 음수 잔액·100% 초과, 사용률 버림, 합계·교체, `goalsExceedBudget` 경계), `CategoryGoalApiTests` 14개(응답 필드, 생성 후 같은 행 교체, 합 = 예산 허용·1원 초과 409와 행 불변, 예산 없음 409, 예산을 낮춘 뒤 `goalsExceedBudget` true와 PUT 409, 멱등 DELETE, 과거 월 허용·미래 월 400, 검증 순서, 사용자별 격리, 미인증 401, 서로 다른 카테고리 동시 PUT의 한도 유지, `withdrawalDuringGoalPutDoesNotDeadlock`), `ExpenseApiTests`의 카테고리 필터 4개(해당 카테고리만 정렬 순서, 커서 페이징, 다른 사용자 제외, 잘못된 값 400), `FlywayBaselineSchemaTests`(네 테이블, 목표 UNIQUE)와 `UserApiTests`(탈퇴가 목표 행도 지우고 롤백됨)를 갱신했다. 처음에 탈퇴를 예산 → 목표 순서가 아니라 목표를 예산보다 먼저 지우게 했더니 목표 PUT과 교착 상태가 날 수 있어 순서를 바꿨고 위 테스트로 막았다. `./gradlew cleanTest test --no-daemon` 통과(테스트 251개, 실패 0개). 2026-11-04 변경: 목표 합 ≤ 예산을 절대 불변식이 아닌 입력 가드로 보고 목표 PUT의 예산 행 `FOR UPDATE` 잠금과 `@Transactional`, `MonthlyBudgetRepository.findForUpdate`를 없앴다. 동시 PUT 경합으로 합이 예산을 넘으면 GET `goalsExceedBudget: true`로 드러난다. 409 코드·검사 순서·응답은 그대로다. 잠금에 의존하던 `concurrentPutsNeverExceedBudget`·`withdrawalDuringGoalPutDoesNotDeadlock`를 지우고, 탈퇴와 겹친 목표 PUT의 사용자 FK 위반이 401임을 `goalPutAfterConcurrentWithdrawalIsUnauthorized`로 고정했다. 탈퇴 삭제 순서는 바꾸지 않았다.

> `APP-008` 검증 기록 (2026-10-29 iOS, 2026-11-02 Android): 근거는 앱 PR #29다. 월별 통계의 "카테고리 목표" 카드가 카테고리마다 남은 금액 또는 초과 금액, 진행 막대, 쓴 금액/목표를 보여주고, 목표 합이 예산보다 크면 초과 안내를 띄운다. 목표 입력 화면은 7개 카테고리를 한 번에 받고 빈칸은 삭제로 보내며, 서버가 카테고리별로 합을 검사하므로 저장 직전에 다시 읽어 지우기 → 줄이기 → 늘리기 순서로 보낸다. 카테고리 지출 화면은 `?category=` 목록을 쓴다. 백엔드 develop `76f6a4d`의 `bootTestRun`에서 예산 없는 달의 GET과 PUT 409 `BUDGET_REQUIRED`, 합 초과 409 `CATEGORY_GOALS_EXCEED_BUDGET`과 합 = 예산 200, 예산을 낮춘 뒤 `goalsExceedBudget: true`와 줄이는 PUT 409, DELETE 204, `category` 필터와 소문자 카테고리 400이 계약과 일치했고 백엔드 계약 변경은 없다. iPhone 18 Pro / iOS 27.0 시뮬레이터에서 Maestro `goals/category-goals`(목표 입력 → 지출 기록 → 카페 초과 → 카페 지출만 표시)가 통과했고(앱 PR #30 이후 재실행 포함), 앱 `lint`·`typecheck`·Jest(476개)가 통과했다. Android와 실기기는 확인하지 않았다. 2026-11-02 Android 추가 확인: Pixel 8 에뮬레이터(Android, AVD `petgyebu`)에서 앱 develop `3485099`와 백엔드 `bootTestRun`으로 새 계정에서 Maestro `goals/category-goals`가 통과했다.

## 후속 — 달력 보기

| ID | 작업과 완료 기준 | 의존 | 상태 |
|---|---|---|---|
| `M-014` | **날짜별 합계 API와 지출 목록 날짜 필터.** `GET /api/v1/months/{month}/daily-totals`는 `month, days`(`date, spentAmount, expenseCount`)를 지출이 있는 날만 `date` 오름차순으로 반환한다(없으면 `days: []`, `month` 오류 400, 미인증 401). `GET /api/v1/months/{month}/expenses?date=YYYY-MM-DD`는 그날 지출만 같은 정렬·`limit`·커서로 반환하고 `{month}` 밖의 날짜·형식 오류·없는 날짜는 400 `INVALID_REQUEST`(`date`)이며 `category`와 함께 쓸 수 있다. 새 테이블·SQL은 없다. 기능 `F-M09`. | `M-005`, `M-008`, `M-013` | [x] |
| `APP-009` | **달력 보기.** 월별 통계 화면에 "달력 / 목록" 탭(기본 "목록")을 두고, 달력 칸에 날짜별 합계를 줄여 보여주며, 날짜를 누르면 그날 합계와 지출 목록(`?date=`)을 보여준다. | `M-014`, `APP-005` | [x] |

> `M-014` 검증 기록 (2026-10-30): `expense/DailySpending`이 `findDayAmounts` 행으로 날짜별 합계·건수를 DB 없이 계산하고 `StatsService.dailyTotals`가 이를 쓴다. 지출 목록의 `date`는 조회 범위 `[from, to)`를 `[date, date + 1일)`로 좁혀 기존 쿼리를 그대로 쓴다. 검증 순서는 `month` → `limit` → `category` → `date` → `cursor`다. 테스트: `DailySpendingTests` 4개, `stats/DailyTotalsApiTests` 9개, `ExpenseApiTests`의 날짜 필터 8개(그날 행만 정렬 순서, 커서 페이징, `category`와 함께, 다른 사용자 제외, 현재 월 미래 날짜 빈 목록, 월 말일이 다음 달을 포함하지 않음, 잘못된 값 400, 검증 순서). `./gradlew cleanTest test --no-daemon` 통과(테스트 272개, 실패 0개).

> `APP-009` 검증 기록 (2026-10-31, iOS·Android): 근거는 앱 PR #32(앱 develop `b7c4334`)다. 월별 통계의 월 이동 아래 "달력 / 목록" 탭은 처음 열 때와 다시 열 때 "목록"이고, "달력"은 일요일 시작 달력에 지출 있는 날만 줄인 금액(버림, `999`·`1천`·`1.2만`·`1억`)을 쓰고 오늘을 표시한다. 첫 선택 날짜는 현재 월이면 서울 기준 오늘, 과거 월이면 1일이며 월을 바꿀 때마다 다시 고른다. 날짜를 누르면 "10월 28일 · 23,000원"과 `?date=` 목록(`category` 없음)을 한 FlatList에서 보여주고 끝에서 다음 페이지를 받는다. 지출이 없으면 "이날은 지출이 없어요". 지출을 수정하고 돌아오면 날짜별 합계와 그날 목록을 다시 받고 선택 날짜와 탭을 유지한다. 그날 목록만 실패하면 달력은 남기고 목록 자리에 다시 시도를 둔다. 백엔드 develop `b62a395`의 `bootTestRun`에서 `daily-totals`와 `?date=` 응답이 계약과 일치했고 백엔드 계약 변경은 없다. Jest(금액 표시 경계값 999·1,000·9,999·10,000·12,800·99,999,999·100,000,000, 1일 요일·말일·윤년 칸 배치, 첫 선택 날짜, 수정 후 복귀 시 선택 유지 등) 508개 통과, lint·typecheck 통과. iPhone 18 Pro / iOS 27.0 시뮬레이터에서 Maestro `stats/calendar-view`(통계 → 달력 → 날짜 선택 → 목록 → 지출 수정 → 합계 13,000원 갱신·오늘 선택 유지 → 지난달 1일 → 이번 달 오늘)를 10/30과 10/31에 통과했고 전체 회귀 28개 흐름도 통과했다. Pixel 8 / API 36 에뮬레이터에서도 같은 흐름이 통과했다. 실기기는 확인하지 않았다. 2026-11-02 QA 후속: 화면을 연 채 자정·월말을 넘기면 기본 선택 날짜가 바뀌던 문제를 앱 PR #37(develop `3485099`)에서 고쳤다. 기본 날짜는 월을 정할 때 한 번 정한다. 늦게 도착한 날짜·월 응답 무시 테스트도 추가했다(Jest 528개 통과). 같은 코드로 iPhone 18 Pro / iOS 27.0과 Pixel 8 에뮬레이터(Android, AVD `petgyebu`)에서 앱 develop `3485099`와 백엔드 `bootTestRun`으로 Maestro `stats/calendar-view`가 통과했다.

## 출시 준비와 후속 실험

| 항목 | 처리 시점·기준 |
|---|---|
| 카카오·구글 개발자 콘솔 키 발급·앱 연결 확인(M-010)과 앱인토스용 토스 로그인 | 실제 키로 앱에서 두 공급자 로그인을 확인한다. 토스 로그인(`TOSS`)은 서버 쪽을 2026-12-02 구현했다(인가 코드 → anonKey 교환, mTLS, 미니앱 Origin CORS). 실제 토스 mTLS 핸드셰이크는 콘솔 발급 인증서로 확인하지 못했고, Secret 생성과 `deploy.yml` 연결은 사용자 확인 뒤 한다([런북 6-3절](11-deploy-runbook.md)). 두 공급자 지원은 MVP 범위다. |
| 이용약관·개인정보처리방침, Cloud Run과 DB(초기 Supabase Free → Cloud SQL) | 출시 준비에서 문안과 실제 배포 환경을 확인한다. 배포 단계는 [인프라 문서](05-infra-stack.md) 5절을 따른다. 현재 백로그 체크로 배포 완료를 주장하지 않는다. |
| 월별 지출 합계 캐시 실험 | 2026-11-02 완료, **비채택**. DB 왕복 약 2ms에서 홈·통계 p95(3회 중앙값)가 모두 50ms 이하라 캐시 구현·정합성 검증은 하지 않았다([2026-11-02 실험 결과](../perf/results/2026-11-02-cache-experiment.md)). 배포 후 실제 DB 왕복으로 다시 확인한다. 출시 필수 조건이 아니다. |
| 요청 본문 DTO 전환 | 2026-11-04 완료. 지출·예산·목표·반려동물 본문을 DTO와 `@Valid`로 바인딩하고 지출 PATCH의 생략/null 구분은 `JsonNullable`로 한다. 틀린 필드를 모두 `fields[]`로 돌려주며 본문 검증이 지출 존재 404·예산 존재 409보다 먼저다. 계약은 [00](00-renewal-development-guide.md)·[08](08-feature-implementation-map.md)을 따른다. |

계좌·자동 거래·이체·환불 거래 연결·자동 분류·거래 이력·사용자별 임계값·푸시·보상·상점·아이템·성장·월 전환 배치는 현재 MVP 작업에 포함하지 않는다. 과거 기록은 별도로 보관하며 이 백로그의 완료 상태에 영향을 주지 않는다.
