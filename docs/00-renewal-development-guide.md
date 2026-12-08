# Petgyebu 리뉴얼 개발 기준

- 갱신: 2026-10-10
- 대상: `petgyebu_backend_renewal` 백엔드와 연결되는 앱
- 상태: **확정된 MVP 제품·데이터·API 계약의 우선 기준**. 후속 결정은 11절에 명시한다.
- 근거: [2026 매형즈 스터디 회의록](https://app.notion.com/p/3eaa117053d780c5b032fbe193c6a9cb?source=copy_link), [사용자 흐름 FigJam](https://www.figma.com/board/viSG5enjuib5thvwwIUY0m), [8개 화면 와이어프레임](https://www.figma.com/design/Ttkey5th2ALEig6hI1IWrz), 이후 사용자와 확정한 결정

## 1. 문서 적용 순서

1. Claude Code는 리뉴얼 작업 전에 이 문서를 읽는다. `docs/01-*.md`~`docs/10-*.md`는 이 기준에 맞춰 재수정했다. 세부 문서가 충돌하면 **이 문서가 우선**한다.
2. `sources/`는 이전 프로젝트의 읽기 전용 자료다. 성장·레벨, 선택적 예산, 70% 상태 경계, 미래 지출 허용, 과거 월 펫 표시, 기존 12개 API 경로를 현행 요구사항으로 가져오지 않는다.
3. 이전 검토 기록인 `docs/04-review-log.md`는 확정된 계약의 근거로 사용하지 않으며 최종 개발 문서 묶음에서도 제외한다.
4. 계약을 변경할 때 관련 문서를 함께 갱신하고 이 기준과 대조한다. 미확정 사항은 추측해 확정하지 않는다.

## 2. 제품 목표와 범위

**핵심 가치:** 사용자가 펫의 현재 상태를 보고 예산 대비 소비를 직관적으로 이해한다. 펫 상태는 현재 월에만 존재한다.

- 사용자가 직접 선택해 입력한 지출만 합산한다. 자동 금융 연동·거래 수집·수입·자동 분류·푸시·보상·상점·아이템은 MVP에서 제외한다.
- CAT 또는 DOG 한 마리를 선택한다. 펫 성장·레벨·경험치와 별도 펫 테이블은 MVP에서 제외한다.
- 카카오·구글 로그인과 iOS의 Sign in with Apple만 제공한다. 이 밖에 스토어 심사자만 쓰는 비밀번호 로그인(`DEMO`)이 있으며 일반 사용자 기능이 아니다. 같은 사람이 각 공급자로 로그인하면 계정은 별개이며 자동 통합하지 않는다.
- 최초 진입은 **로그인 → 펫 선택 → 현재 월 예산 설정 → 현재 월 홈**이다. 펫 선택과 현재 월 예산은 홈 진입 전 필수다.
- 새 달에는 직전 달 예산을 입력란에 미리 보여준다. 사용자가 확인하거나 변경해 저장하기 전에는 새 달 예산을 자동 생성하지 않는다.
- 성공 판단의 우선 기준은 사용자가 숫자를 보지 않고 펫 상태의 의미를 이해하는지다. 상태 갱신을 이해하고 계속 기록하는지도 본다. 목표 수치는 아직 정하지 않았다.

## 3. 화면과 사용자 흐름

### 현재 월과 과거 월

- 현재 홈의 정보 순서는 **펫 상태 → 예산 잔액·사용률 → 지출 기록**이다. 지출이 0건이면 안정 상태와 첫 기록 안내를 보여준다. `GET /api/v1/home`은 현재 월 전용이다.
- 지난달을 포함한 과거 월은 지출 합계·예산·사용률·카테고리 등 **숫자만** 보여준다. 과거 펫 이미지·표정·상태는 표시하지 않는다.
- 월 선택기에는 현재 월과 모든 과거 월을 제공한다. 지출이 없는 달도 선택할 수 있으며 0원·0건으로 표시한다. 미래 월은 선택할 수 없다.
- 과거 월에 예산이 없어도 지출 총액·건수·카테고리 통계는 보여준다. 예산·사용률·예산 잔액은 미설정으로 표시한다. 통계 API는 예산이 없는 현재 월도 409 없이 같은 방식으로 응답한다.
- 예산은 **2000-01부터 서울 기준 현재 월까지** 설정·수정한다. 잘못 넣은 과거 예산을 고치거나 예산이 없던 과거 월에 새로 넣을 수 있다. 미래 월 예산은 미리 저장하지 않고, 예산 삭제(미설정으로 되돌리기)는 없다. 과거 월 예산을 바꾸면 그 달 통계의 예산·사용률·잔액만 바뀌며 홈·펫 상태·인사이트 예측은 현재 월 예산만 쓴다. 과거 지출의 조회·수정·삭제는 허용한다.

### 상세 통계와 지출 내역

- 상세 통계 순서는 `월 선택 → 지출 총액·건수 → 카테고리별 금액·비중 → 전체 지출 내역`이다. 최대 7개 카테고리는 일반 세로 스크롤을 사용한다.
- 월 선택 아래의 "달력 / 목록" 탭에서 "달력"은 날짜별 지출 합계를 달력으로 보여주고 날짜를 누르면 그날 지출 목록을 보여준다. 기본은 "목록"이며 "목록"은 위 순서 그대로다. 달력은 항상 전체 카테고리 기준이다.
- 카테고리는 지출이 있는 항목만 금액 내림차순으로 보여준다. 동률이면 고정 코드 순서 `FOOD, CAFE, TRANSPORT, SHOPPING, HEALTH, LIVING, OTHER`를 사용한다.
- 지출 목록은 무한 스크롤이다. 날짜 내림차순, 같은 날짜에서는 ID 내림차순으로 정렬한다. 초기·추가 로딩, 빈 목록, 재시도, 마지막 페이지를 구분한다.
- 메모가 있으면 목록 제목은 메모, 보조 정보는 날짜·카테고리다. 메모가 없으면 카테고리 이름을 제목으로, 날짜를 보조 정보로 보여준다. 금액은 항상 표시한다. 긴 제목은 목록에서 한 줄로 줄이고 수정 화면에서 전체를 볼 수 있다.
- 지출 수정은 입력 화면을 재사용해 기존 값을 미리 채운다. 수정 화면에만 삭제 동작을 두고 삭제 전에 확인한다. 수정 후에는 **수정된 날짜가 속한 월의 목록**으로 이동한다.
- 지출 생성·수정·삭제 후 관련 월의 목록·통계를 다시 조회한다. 날짜가 다른 월로 이동하면 이전 월과 새 월을 모두 갱신한다. 현재 월이 영향을 받으면 펫 상태도 갱신한다.

## 4. 금액 계산과 펫 상태

월 경계는 `Asia/Seoul`의 `[월 첫날, 다음 달 첫날)`이다. 사용자와 월에 속한 현재 지출 레코드의 금액 합계가 `spentAmount`다. 예산은 1원 이상 1억 원(100,000,000) 이하의 원화 정수다.

- `budgetBalanceAmount = budgetAmount - spentAmount`. 양수면 남은 금액, 0이면 예산 도달, 음수면 절댓값만큼 초과다. 예산이 없는 월의 통계(현재 월 포함)에서는 `null`이다.
- 실제 사용률은 `spentAmount / budgetAmount × 100`이다. **상태 판정은 표시값으로 반올림·절삭하기 전의 원래 비율**로 한다.
- API의 `usagePercent`는 소수 첫째 자리에서 **버림**한 값이다. 앱은 소수부가 0이면 `.0`을 숨긴다. 따라서 실제 49.99%는 49.9%·안정, 정확히 50%는 50%·주의다.

| 실제 사용률 | `petState` | 펫 연출 |
|---|---|---|
| 0% 이상 50% 미만 | `STABLE` | 편안한 자세와 표정 |
| 50% 이상 80% 미만 | `CAUTION` | 눈이 커지고 남은 예산에 집중 |
| 80% 이상 100% 미만 | `WARNING` | 시선이 사용자와 예산 사이를 오가고 앞발이 조금 안절부절 |
| 100% 이상 | `BUDGET_REACHED` | 움직임을 멈추고 빈 예산 게이지를 놀란 눈으로 바라봄 |

- 정확히 50%, 80%, 100%는 각각 새 구간에 속한다. 30%는 별도 상태 경계가 아니다.
- 100% 초과도 다섯 번째 펫 상태를 만들지 않는다. `budgetBalanceAmount < 0`으로 초과 문구와 절댓값을 표시한다.
- 정확히 100%는 “예산을 모두 사용했어요” 방향이다. 표정은 ‘벌써 다 썼어요…’라는 인상을 주되 실제 문구에 ‘벌써’를 강제하지 않는다. 비난·질병·처벌의 이미지와 문구를 피한다.
- 예산을 현재 월 중간에 수정하면 합계는 그대로 두고 사용률·잔액·펫 상태를 새 예산으로 즉시 다시 계산한다.
- 펫 종류를 변경하면 현재 월 홈의 펫 종류만 바뀐다. 지출·예산과 과거 월의 숫자는 그대로다.

## 5. 지출 입력과 카테고리 통계

| 항목 | 규칙 |
|---|---|
| `amount` | 필수, 원화 정수, 1원 이상 1억 원(100,000,000) 이하 |
| `expenseDate` | 앱 입력칸은 오늘로 미리 채움. API 요청에는 필수. `Asia/Seoul` 기준 2000-01-01부터 오늘까지만 허용 |
| `category` | `FOOD, CAFE, TRANSPORT, SHOPPING, HEALTH, LIVING, OTHER`. 생성 시 생략하거나 `null`이면 `OTHER` |
| `memo` | 선택. DB `TEXT`, 앱·서버 최대 100자(유니코드 코드 포인트). NUL 문자(U+0000)는 400. 생성·수정 시 빈칸·공백만 있으면 `null`, 생성 시 생략도 `null` |
| 중복 | 같은 날짜·금액·카테고리의 여러 지출 허용 |
| 취소·환불 | 전체 취소는 지출 삭제, 일부 환불은 금액 수정. 별도 환불 거래·변경 이력은 MVP 제외 |

`PATCH`에서는 보내지 않은 필드를 유지한다. `memo: null`은 메모 삭제다. `amount`, `expenseDate`, `category`를 명시적으로 `null`로 보내면 입력 오류다. 본문 검증(객체가 아니면 `요청 본문을 읽을 수 없습니다.`, 틀린 필드는 모두 `fields`에 담김)은 지출 존재·소유 404보다 먼저이므로, 없는 지출 ID에 잘못된 본문을 보내도 404가 아니라 400이다. 생성의 `OTHER` 기본값은 수정에는 적용하지 않는다. `PATCH`는 보낸 필드의 열만 한 `UPDATE` 문장으로 바꾸고 저장된 행을 응답하므로, 잠금 없이도 같은 지출의 동시 수정이 서로 다른 필드의 변경을 옛 값으로 덮지 않는다. 같은 필드를 동시에 바꾸면 나중에 커밋된 값이 남는다.

카테고리 비중 `sharePercent = 카테고리 지출 / 월 지출 총액 × 100`은 **소수 첫째 자리 반올림**이다. 표시값의 합이 99.9% 또는 100.1%여도 실제 금액을 조정하지 않는다. 월 지출이 0건이면 총액 0원·건수 0건, 카테고리 배열은 비운다.

## 6. 계정과 인증

- 카카오·구글·Apple 로그인 성공 시 서버가 자체 액세스·리프레시 토큰을 발급한다. 앱을 닫았다 열어도 로그인을 유지한다.
- **한 계정에는 한 활성 로그인만** 둔다. 새 로그인은 이전 로그인과 토큰을 무효화한다. 액세스 토큰은 15분, 리프레시 토큰은 마지막 사용 후 30일 동안 유효하다. 30일 사용하지 않으면 소셜 로그인을 다시 한다.
- 토큰 갱신마다 새 액세스·리프레시 토큰을 발급하고 이전 리프레시 토큰은 무효화한다. 앱은 새 토큰으로 교체한다. 같은 리프레시 토큰으로는 갱신이 한 번만 성공하므로 앱은 갱신 요청을 한 번에 하나만 보내고, 진행 중인 갱신 결과를 다른 요청이 함께 사용한다.
- `active_session_id`는 **이번 로그인**의 식별자다. 앱 설치나 휴대폰 식별자인 `device_id`와 다르다. 액세스 토큰의 세션 ID를 현재 사용자 값과 비교해 새 로그인·로그아웃 후 이전 액세스 토큰도 거부한다.
- `users`에는 `last_login_time`, `active_session_id`, `refresh_token_hash`, `refresh_token_expires_at`을 둔다. 원본 리프레시 토큰은 DB에 저장하지 않는다. `last_login_time`은 소셜 로그인 성공 시 갱신한다.
- `device_id`는 MVP 테이블에 추가하지 않는다. 기기 관리·푸시의 목적과 식별 방식이 정해질 때 재검토한다.
- 앱인토스 미니앱은 공급자 `TOSS`로 로그인한다(`POST /api/v1/auth/login/toss`). 미니앱이 받은 인가 코드를 `credential`로 보내면 서버가 앱인토스 파트너 API로 교환(mTLS)해 `anonKey`를 받고 이를 `provider_user_id`로 쓴다. 코드는 한 번만 쓸 수 있다. 토스가 코드를 거부하면(`4011`) `401 SOCIAL_LOGIN_FAILED`, 그 밖의 교환 실패·장애·mTLS 인증서 미설정은 `503 SOCIAL_LOGIN_UNAVAILABLE`이다. `TOSS` 탈퇴는 카카오·구글처럼 본문 없이 바로 삭제한다. 미니앱의 웹 Origin은 `PETGYEBU_CORS_ALLOWED_ORIGINS`로만 허용한다. 설정은 [배포 절차](11-deploy-runbook.md) 6-3절.
- 로그아웃 요청은 현재 리프레시 토큰으로 서버의 활성 로그인을 지우고 204로 응답한다. 앱도 보관한 토큰을 지운다.
- 탈퇴 시 사진 인식 호출 수 → 지출 → 월 예산 → 카테고리 목표 → 사용자 순으로 **한 DB 트랜잭션에서 명시적으로 삭제**한다. DB `ON DELETE CASCADE`는 사용하지 않는다. 탈퇴 후 남은 토큰은 거부한다. 탈퇴와 겹친 지출 생성·예산 PUT이 사용자 FK 위반으로 실패하면 `401 UNAUTHORIZED`다. 탈퇴와 겹친 목표 PUT은 잠금 없이 한 문장씩 실행되므로 탈퇴가 예산을 지우고 먼저 커밋했으면 `409 BUDGET_REQUIRED`, 예산 조회 뒤 upsert 전에 사용자가 지워졌으면 사용자 FK 위반으로 `401 UNAUTHORIZED`, upsert가 먼저 커밋됐으면 200이고 그 목표 행은 탈퇴가 지운다(사용자 삭제 전에 끼어들었으면 아래 재시도로 지운다). 탈퇴 중 같은 사용자의 행이 끼어들어 FK 위반이 나면 삭제 트랜잭션을 처음부터 다시 실행한다(최대 3회, 모두 실패하면 `500 INTERNAL_ERROR`).
- 탈퇴 요청 본문은 선택이며 `{ "appleAuthorizationCode": "..." }`다. 카카오·구글 사용자는 본문을 무시하고 204를 돌려준다(`Content-Type: application/json`인데 JSON이 깨졌으면 공급자와 관계없이 전역 처리기가 `400 INVALID_REQUEST`를 돌려준다). Apple 사용자는 코드가 없거나 비어 있거나 4,096자를 넘으면 `400 INVALID_REQUEST`(`appleAuthorizationCode`)다. 서버는 코드를 Apple 토큰 엔드포인트로 교환하고 응답의 `id_token`을 위 Apple 검증기로 확인해 `sub`가 이 사용자의 `provider_user_id`와 같은지 본다. `invalid_grant`(코드 만료·재사용)·`id_token` 검증 실패·`sub` 불일치는 `400 APPLE_REAUTH_FAILED`(401은 앱이 세션 종료로 처리하므로 쓰지 않는다), Apple 장애·타임아웃·키 설정 누락·그 밖의 Apple 오류는 `503 SOCIAL_LOGIN_UNAVAILABLE`이며 어느 오류에서도 아무것도 지우지 않는다. 받은 `refresh_token`의 철회(`/auth/revoke`)는 DB 트랜잭션 밖에서 삭제 전에 한다. 이미 삭제된 사용자의 재요청은 Apple을 호출하지 않고 204다. Apple client secret은 요청마다 ES256 JWT(`kid`=`PETGYEBU_APPLE_KEY_ID`, `iss`=`PETGYEBU_APPLE_TEAM_ID`, `sub`=`PETGYEBU_APPLE_CLIENT_ID`, 유효 5분)로 만들며 `PETGYEBU_APPLE_PRIVATE_KEY`(`.p8` PEM)가 깨져 있으면 앱 시작이 실패한다. 키 값이 비어 있으면 앱은 뜨고 Apple 로그인도 되며 Apple 사용자 탈퇴만 503이다. `bootTestRun`의 가짜 처리기는 로그인 credential `ok:<id>`를 받고, 탈퇴 코드는 `ok:<id>`가 사용자와 맞으면 성공, `unavailable`이면 503, 그 밖은 `APPLE_REAUTH_FAILED`로 처리한다.

## 7. 데이터 모델과 제약

논리 테이블은 **`users`, `expenses`, `monthly_budgets`, `category_goals`, `photo_scan_usage` 다섯 개**다. 펫 상태·월 합계·사용률을 영구 컬럼이나 별도 테이블에 저장하지 않는다.

| 테이블 | 확정된 주요 필드와 근거 |
|---|---|
| `users` | `id`, `provider`(KAKAO/GOOGLE/APPLE/DEMO/TOSS), `provider_user_id`(공급자가 해당 사용자에게 부여한 ID), `pet_type`(온보딩 전 NULL), `created_at`, `last_login_time`, `active_session_id`, `refresh_token_hash`, `refresh_token_expires_at`. 별도의 `provider_id`는 `provider_user_id`와 같은 뜻이므로 두지 않는다. |
| `expenses` | `id`, `user_id`, `amount`, `expense_date`, `category`, `memo`(`TEXT`), `created_at`, `updated_at`. `amount`는 이 테이블에서 지출액을 뜻한다. `idempotency_key`(`UUID`, NULL 허용)는 `(user_id, idempotency_key)`가 NULL이 아닐 때만 유일하다. |
| `monthly_budgets` | `id`, `user_id`, `budget_month`(연도 포함, 해당 월 1일의 `DATE`), `amount`, `created_at`, `updated_at`. `amount`는 이 테이블에서 월 예산을 뜻한다. |
| `category_goals` | `id`, `user_id`, `goal_month`(해당 월 1일의 `DATE`), `category`(`VARCHAR(20)`), `amount`, `created_at`, `updated_at`. `amount`는 이 테이블에서 카테고리 월 목표 금액을 뜻한다. |
| `photo_scan_usage` | `user_id`(FK), `scan_date`(서울 날짜 `DATE`), `count`. PK `(user_id, scan_date)`. 사진으로 지출 채우기(F-M10)의 사용자별 하루 호출 수이며 사진·결과는 저장하지 않는다. 탈퇴 시 삭제한다. |

- `expenses.user_id`, `monthly_budgets.user_id`, `category_goals.user_id`, `photo_scan_usage.user_id`는 DB FK를 유지하되 `ON DELETE CASCADE`를 두지 않는다.
- `UNIQUE(provider, provider_user_id)`, `UNIQUE(user_id, budget_month)`, `UNIQUE(user_id, goal_month, category)`를 둔다. 동일 사용자·월 예산 PUT과 동일 사용자·월·카테고리 목표 PUT의 동시 요청은 단일 upsert로 한 행만 유지한다.
- 지출 목록을 위해 `(user_id, expense_date DESC, id DESC)` 인덱스를 둔다. 내용이 같은 지출은 막지 않으며, 지출의 UNIQUE는 재시도 중복 방지용 부분 인덱스 `(user_id, idempotency_key)`(키가 NULL이 아닐 때만)뿐이다.
- 필수 필드의 `NOT NULL`, 합의한 FK·UNIQUE는 DB에 둔다. **금액 양수, 카테고리 7개, `budget_month`의 월 첫날 정규화 같은 업무 규칙은 애플리케이션에서 검증**하며 DB `CHECK`는 두지 않는다. API를 거치지 않는 직접 DB 변경은 이 검증을 우회하므로 마이그레이션·운영 절차에서 별도 확인한다.
- `budget_month`는 단순한 월 번호가 아니다. API의 `YYYY-MM`을 서버가 해당 월 1일로 변환해 저장한다. 날짜·금액·카테고리 검증과 탈퇴 트랜잭션은 테스트한다.

## 8. API 경로와 응답 계약

접두사는 `/api/v1`, `{month}`는 `YYYY-MM`이다. **23개 동작, 18개 고유 경로**다. 로그인 요청의 credential은 카카오 SDK 액세스 토큰·구글 ID 토큰·Apple identity token이다(스토어 앱 기준, Apple은 iOS만).

| # | 메서드 | 경로 | 확정된 용도 |
|---:|---|---|---|
| 1 | POST | `/api/v1/auth/login/{provider}` | 카카오·구글·Apple·앱인토스(`toss`) 로그인과 심사용(`demo`) 로그인 |
| 2 | POST | `/api/v1/auth/refresh` | 리프레시 토큰 교체 및 새 토큰 발급 |
| 3 | POST | `/api/v1/auth/logout` | 현재 로그인 무효화 |
| 4 | GET | `/api/v1/users/me` | `id, provider, petType` 조회. `provider`는 `KAKAO\|GOOGLE\|APPLE\|DEMO\|TOSS`, `petType`은 `CAT\|DOG`, 선택 전 `petType: null` |
| 5 | DELETE | `/api/v1/users/me` | 회원 탈퇴. 선택 본문 `{appleAuthorizationCode}`(Apple 사용자만 필수) |
| 6 | PUT | `/api/v1/users/me/pet` | CAT/DOG 선택·변경, 갱신된 내 정보 반환. `petType` 생략·`null`·그 외 값은 400 `INVALID_REQUEST`(`CAT 또는 DOG만 허용합니다.`), 문자열이 아니면 `형식이 올바르지 않습니다.` |
| 7 | GET | `/api/v1/home` | 현재 월 펫·금액 요약 |
| 8 | GET | `/api/v1/months/{month}/budget` | 해당 월 예산 조회, 미설정 시 `amount: null`. `{month}`는 지출 목록과 같이 2000-01부터 서울 기준 현재 월까지의 `YYYY-MM`만 허용하고 그 외는 400 `INVALID_REQUEST`(`month`) |
| 9 | PUT | `/api/v1/months/{month}/budget` | 2000-01부터 서울 기준 현재 월까지 예산 생성·변경. 본문(`amount`)을 `month`보다 먼저 검사한다. `amount`는 1~100000000 정수이며 범위 밖·생략·`null`은 `1 이상 100000000 이하의 정수여야 합니다.`, JSON 타입이 틀리면 `형식이 올바르지 않습니다.`. 미래 월과 형식 오류는 400 `INVALID_REQUEST`(`month`) |
| 10 | POST | `/api/v1/expenses` | 지출 생성. 선택 헤더 `Idempotency-Key`(UUID)가 있으면 같은 사용자·키·내용의 재시도는 새로 만들지 않고 200과 기존 지출을 돌려준다 |
| 11 | GET | `/api/v1/months/{month}/expenses` | 지출 커서 목록. 선택 `category`(7개 값)로 한 카테고리만 거를 수 있다. 같은 정렬·`limit`·커서 규칙이며 잘못된 값은 400 `INVALID_REQUEST`(`category`). 선택 `date`(`YYYY-MM-DD`)로 그날 지출만 거를 수 있으며 `{month}` 안의 날짜여야 하고 아니면 400 `INVALID_REQUEST`(`date`). 현재 월의 미래 날짜는 200과 빈 목록이다. `category`와 함께 쓸 수 있다 |
| 12 | GET | `/api/v1/expenses/{expenseId}` | 지출 단건 조회·수정 초기값 |
| 13 | PATCH | `/api/v1/expenses/{expenseId}` | 지출 일부 수정, 날짜의 월 이동 가능 |
| 14 | DELETE | `/api/v1/expenses/{expenseId}` | 지출 삭제 |
| 15 | GET | `/api/v1/months/{month}/stats` | 현재·과거 월 숫자 통계 |
| 16 | GET | `/api/v1/insights` | 서울 기준 오늘의 카테고리별 이번 주·지난주 같은 요일 범위 비교와 현재 월 예산 소진 예측. 요청 파라미터 없음, 펫·예산 미설정이어도 200 |
| 17 | GET | `/api/v1/months/{month}/category-goals` | 그 달 카테고리 목표와 사용 현황. 목표·예산이 없어도 200 |
| 18 | PUT | `/api/v1/months/{month}/category-goals/{category}` | 카테고리 목표 생성·변경. 본문(`amount`, 예산 PUT과 같은 규칙) → `month` → `category` 순으로 검사한다. 그 달 예산이 필요하고 목표 합이 예산을 넘으면 409 |
| 19 | DELETE | `/api/v1/months/{month}/category-goals/{category}` | 카테고리 목표 삭제, 목표가 없어도 204 |
| 20 | GET | `/api/v1/months/{month}/daily-totals` | 그 달 날짜별 지출 합계(달력용). 지출이 있는 날만 담고 지출이 없어도 200 |
| 21 | POST | `/api/v1/expenses/photo-scan` | 사진으로 지출 채우기(F-M10). `{image(base64, 5MB 이하), mediaType}` → `{items:[{amount, expenseDate, dateEstimated, category, merchant}]}`. 읽기만 하며 저장은 앱이 지출 생성 API로 한다. 하루 한도 초과 429 `PHOTO_SCAN_LIMIT_EXCEEDED`, 읽기 장애·키 누락 503 `PHOTO_SCAN_UNAVAILABLE` |
| 22 | POST | `/api/v1/expenses/batch` | 지출 묶음 생성(F-M10). `{expenses:[{amount, expenseDate, category?, memo?}]}` 1~20건, 항목 규칙은 `POST /expenses`와 같다 → `{expenses:[지출...]}`(요청 순서), 201. 전부 저장되거나 한 건도 저장되지 않는다. 비었거나 21건 이상이면 400 `INVALID_REQUEST`(`expenses`), 항목 오류는 `expenses[i].amount`처럼 0부터 센 경로다. 선택 헤더 `Idempotency-Key`(UUID)가 있으면 같은 사용자·키·내용(항목 수 포함)의 재시도는 200과 같은 목록이고, 같은 키에 항목 수나 내용이 다르면 409 `IDEMPOTENCY_KEY_REUSED`다. 묶음 저장 뒤 어느 달이든 1,000건을 넘으면 409 `MONTHLY_EXPENSE_LIMIT_EXCEEDED`이고 0건 저장한다. 항목 키는 요청 키와 순번으로 만든다(DB 변경 없음) |
| 23 | POST | `/api/v1/expenses/batch-delete` | 지출 묶음 삭제(F-M03). `{ids:[양의 정수...]}` 1~100건, 중복 ID는 하나로 본다 → `{deletedCount}`, 200. 없는 ID와 다른 사용자의 ID는 건너뛰고 404를 내지 않으며 지운 건수에서 뺀다. 한 DELETE 문장이라 원자적이다. 비었거나 101건 이상이면 400 `INVALID_REQUEST`(`ids`), 0 이하·null 항목은 `ids[i]`(0부터)다. DB 변경 없음 |

### 공통 응답 필드

- 지출 생성·단건 조회·수정과 목록의 각 `item`은 `id, amount, expenseDate, category, memo`를 같은 형식으로 반환한다. 메모가 없으면 `memo: null`이다. DB의 `created_at`·`updated_at`은 화면 응답에 넣지 않는다.
- 예산 GET/PUT은 `{month, amount}`를 반환한다. PUT 요청은 `{amount}`다. 미설정 과거 월은 `amount: null`이다.
- 홈은 `month, petType, petState, budgetAmount, spentAmount, usagePercent, budgetBalanceAmount`를 반환한다. 카테고리·지출 목록은 포함하지 않는다.
- 통계는 `month, budgetAmount, spentAmount, expenseCount, usagePercent, budgetBalanceAmount, categories`를 반환한다. 각 카테고리는 `category, spentAmount, expenseCount, sharePercent`를 가진다. **펫 필드는 통계에 없다.** 예산이 없는 월은 과거·현재 모두 200으로 `budgetAmount, usagePercent, budgetBalanceAmount`만 `null`이다.
- 날짜별 합계는 `month, days`를 반환한다. `days`는 지출이 있는 날만 `date` 오름차순으로 담고 각 항목은 `date`(`YYYY-MM-DD`, 서울 기준), `spentAmount`, `expenseCount`를 가진다. 지출이 없는 달은 `days: []`다. `spentAmount`·`expenseCount`의 합은 같은 달 통계의 값과 같다. `{month}` 오류는 통계와 같은 400 `INVALID_REQUEST`(`month`), 인증 실패 401 외 오류 응답은 없다.
- 목표 GET은 `month, budgetAmount, goalTotalAmount, goalsExceedBudget, goals`를 반환한다. `goals`는 목표가 있는 카테고리만 `Category` 선언 순서로 담고 각 항목은 `category, goalAmount, spentAmount, remainingAmount, usagePercent`를 가진다. `spentAmount`는 통계의 카테고리 `spentAmount`와 같은 값, `remainingAmount = goalAmount - spentAmount`(음수면 초과), `usagePercent`는 홈·통계와 같이 소수 첫째 자리에서 버리며 100을 넘을 수 있다. 예산이 없으면 `budgetAmount: null`, `goalsExceedBudget: false`다. 목표 PUT 요청은 `{amount}`(1원 이상 1억 원 이하 정수)이고 200 `{month, category, amount}`를 반환한다. DELETE는 204다.
- 인사이트는 `today, weekly, forecast`를 반환한다. `weekly`는 `thisWeek{from,to}`, `lastWeek{from,to}`(월요일 시작 달력 주, 이번 주 월요일~오늘과 7일 전 같은 요일 범위, 양 끝 포함)와 `categories`(`category, thisWeekAmount, lastWeekAmount, changeAmount = 이번 주 - 지난주`)를 가진다. `categories`는 두 범위 중 한쪽에라도 지출이 있는 카테고리만 `changeAmount` 내림차순·동률 `Category` 선언 순서이며 지출이 없으면 빈 배열이다. `forecast`는 `status, dailyAverageAmount, exhaustionDate`를 가진다. 인증 실패 401 외 오류 응답은 없다.
- 로그인과 토큰 갱신 응답은 `accessToken, refreshToken, accessExpiresInSeconds`를 반환한다. 액세스 만료 초는 `900`이다. 갱신 요청은 현재 `refreshToken`을 보낸다. 로그아웃도 현재 리프레시 토큰으로 요청한다.
- 로그인 요청 본문은 `{credential}`이다. `credential`은 4,096자 이하이며 넘으면 공급자 호출 전에 `400 INVALID_REQUEST`(`credential`)이다. `credential`은 카카오는 SDK가 발급한 액세스 토큰, 구글은 Google Sign-In의 ID 토큰, Apple은 Sign in with Apple의 identity token이다. 서버는 카카오 토큰 정보 API(`app_id` 일치)와 구글 JWKS(서명·`iss`·`aud`·`exp`)로 확인하고, Apple은 Apple JWKS(`https://appleid.apple.com/auth/keys`, RS256, `iss`=`https://appleid.apple.com`, `aud`=`PETGYEBU_APPLE_CLIENT_ID`)로 확인해 `sub`를 `provider_user_id`로 쓴다. 토큰이 틀리면 `401 SOCIAL_LOGIN_FAILED`, 공급자 장애·응답 이상·해당 공급자 설정 누락이면 `503 SOCIAL_LOGIN_UNAVAILABLE`이다. `{provider}`는 `kakao`·`google`·`apple`·`demo`·`toss`이며 대소문자를 구분하지 않는다. `demo`는 스토어 심사자용이며 `credential`이 데모 비밀번호(`PETGYEBU_DEMO_PASSWORD`)다. 서버는 UTF-8 바이트를 상수 시간으로 비교해 맞으면 고정 사용자 ID `reviewer`로 `(DEMO, reviewer)` 사용자를 찾거나 만든다. 틀리면 `401 SOCIAL_LOGIN_FAILED`(경고 로그에 입력값·비밀번호를 남기지 않는다), 설정이 비어 있으면 `503 SOCIAL_LOGIN_UNAVAILABLE`이다. 설정값이 1~23자면 앱 시작이 실패하고 24자 이상만 쓸 수 있다. `DEMO` 탈퇴는 카카오·구글처럼 본문 없이 바로 삭제하며 다시 로그인하면 새 사용자가 만들어진다. 한 활성 로그인 규칙이 그대로라 심사자 둘이 동시에 쓰면 서로 로그아웃시킨다(받아들인다). `bootTestRun`의 가짜 처리기는 `demo`에도 `ok:<id>`를 받는다. 운영 절차는 [배포 절차](11-deploy-runbook.md) 6-2절. 로그인·갱신·로그아웃 세 경로는 `Authorization` 헤더가 있어도 무시하므로 만료된 액세스 토큰으로도 갱신·로그아웃할 수 있다.

### 예산 소진 예측 (`forecast`)

`d` = 서울 기준 오늘의 일, `spent` = 현재 월 1일~오늘 지출 합계(홈 `spentAmount`와 같다), `budget` = 현재 월 예산. 아래 순서로 처음 맞는 상태 하나다.

| 순서 | 조건 | `status` | `dailyAverageAmount` | `exhaustionDate` |
|---|---|---|---|---|
| 1 | 현재 월 예산 없음 | `NO_BUDGET` | `null` | `null` |
| 2 | `spent >= budget` | `BUDGET_REACHED` | `null` | `null` |
| 3 | `d <= 3` | `TOO_EARLY` | `null` | `null` |
| 4 | `spent == 0` | `WITHIN_BUDGET` | `0` | `null` |
| 5 | `n = ceil(budget × d / spent)`가 그 달 일수 이하 | `WILL_EXHAUST` | `floor(spent / d)` | 그 달 `n`일 |
| 6 | 그 외 | `WITHIN_BUDGET` | `floor(spent / d)` | `null` |

- `n`은 정수 올림 나눗셈으로 계산하며 `n > d`다. 정확히 그 달 마지막 날에 예산에 닿으면 `WILL_EXHAUST`다. 예산을 달 중간에 바꾸면 다음 요청부터 새 예산으로 계산한다.

### 지출 목록과 오류

- `GET /months/{month}/expenses`의 `limit` 기본값은 20, 최대 50이다. 첫 요청에는 `cursor`가 없다. 응답은 `items`와 `nextCursor`이며 마지막 페이지는 `nextCursor: null`이다.
- 커서는 앱이 해석하지 않는 이어보기 표식이며 발급받은 사용자·월에만 유효하다. 월을 바꾸거나 지출을 생성·수정·삭제하면 앱은 커서를 버리고 첫 페이지부터 다시 조회한다. 잘못된 형식이나 다른 사용자·월의 커서는 `400 INVALID_CURSOR`다. `limit`이 1~50 밖이면 보정하지 않고 `400 INVALID_REQUEST`다. `{month}`가 미래 월이거나 2000-01 이전이면 `400 INVALID_REQUEST`다.
- 앱은 내 정보와 현재 월 예산을 확인한 뒤 홈으로 이동한다. 설정 전 홈 호출은 `409 PET_REQUIRED` 또는 `409 BUDGET_REQUIRED`다. 둘 다 빠졌다면 펫 선택을 먼저 안내한다.
- 공통 오류 응답은 `code`와 `message`를 가진다. 입력 오류에는 해당 필드 정보를 추가한다. 잘못된 입력은 400, 로그인 필요·무효 토큰은 401, 없거나 다른 사용자의 지출 ID는 구분 없이 `404 EXPENSE_NOT_FOUND`다. 프레임워크 단계 오류도 같은 형식이다: 없는 경로 `404 NOT_FOUND`(인증 후), 지원하지 않는 메서드 `405 METHOD_NOT_ALLOWED`(`Allow` 헤더 포함), 지원하지 않는 Content-Type `415 UNSUPPORTED_MEDIA_TYPE`, 처리되지 않은 서버 오류 `500 INTERNAL_ERROR`(내부 오류 내용은 응답에 넣지 않는다). 모든 요청 본문은 8MB(8,388,608바이트) 이하여야 하며, 넘으면 인증보다 먼저 본문을 읽지 않고 필드 없는 `400 INVALID_REQUEST`(`요청 본문이 너무 큽니다.`)를 돌려준다.
- 요청 본문 필드의 JSON 타입이 틀리면(예: 로그인 `credential`이 문자열이 아님, 정수 필드에 문자열·소수 `1.5`·`1e3`, 문자열 필드에 숫자) 해당 필드를 가리키는 `400 INVALID_REQUEST`(`fields`, 메시지 `형식이 올바르지 않습니다.`)다. JSON이 깨졌거나 객체가 아니면 필드 없이 `400 INVALID_REQUEST`(`요청 본문을 읽을 수 없습니다.`)다. 정의되지 않은 속성은 무시한다.
- `POST /expenses`의 `Idempotency-Key` 헤더는 선택이며 없으면 매번 새 지출을 만든다. 값은 표준 36자 UUID(대소문자 무관)이며 형식이 틀리면 `400 INVALID_REQUEST`(`Idempotency-Key`)다. 본문 검증이 키 형식 검증과 키 조회보다 먼저다. `POST /expenses` 본문의 틀린 필드는 `fields[]`에 모두 보고한다(순서 보장 없음). JSON 타입이 틀린 값(`amount`에 문자열·소수·불리언, `memo`에 숫자 등)은 그 필드 하나와 `형식이 올바르지 않습니다.`로 응답하고, 숫자가 든 문자열 메모(`"1234"`)는 허용한다. 정규화 후 비교하므로 `memo` 생략과 공백만 있는 문자열, `category` 생략과 `OTHER`는 같은 내용이다. 같은 사용자·같은 키에 정규화 후 `amount`·`expenseDate`·`category`·`memo`가 같으면 `200`과 기존 지출, 본문이 다르면 `409 IDEMPOTENCY_KEY_REUSED`다. 지출을 삭제하면 그 키로 다시 `201`로 만들 수 있다.
- 월 지출 건수 상한: 사용자별로 `expenseDate`가 속한 월마다 지출은 최대 1,000건이다. 그 달이 이미 1,000건이면 `POST /expenses`는 `409 MONTHLY_EXPENSE_LIMIT_EXCEEDED`이고 행을 만들지 않는다. 검사 순서는 본문 → `Idempotency-Key` 형식 → 기존 키 재시도(가득 찬 달이어도 `200`) → 상한이다. `PATCH /expenses/{expenseId}`는 날짜가 다른 월로 바뀔 때만 대상 월을 같은 기준으로 검사하며(본문 검증 → 존재·소유 404 → 상한) 거부되면 행은 바뀌지 않는다. 같은 월 안의 수정은 상한을 보지 않는다. 잠금 없이 건수만 확인하므로 경계에서 동시에 처리 중인 생성 요청 수(인스턴스당 동시 요청 수 × 인스턴스 수)만큼 상한을 넘을 수 있다. 한 번 넘으면 이후 요청은 모두 거부된다.
- 인증 관련 오류 코드: 입력 오류 `400 INVALID_REQUEST`(`fields` 포함), 공급자 확인 실패 `401 SOCIAL_LOGIN_FAILED`, 토큰 없음·무효·만료·종료된 로그인 `401 UNAUTHORIZED`(사유 구분 없음), 공급자 장애·응답 이상·설정 누락 `503 SOCIAL_LOGIN_UNAVAILABLE`, Apple 재인증 실패 `400 APPLE_REAUTH_FAILED`.
- 사진 인식(F-M10) 오류 코드: 하루 한도 초과 `429 PHOTO_SCAN_LIMIT_EXCEEDED`, 읽기 장애·키 누락 `503 PHOTO_SCAN_UNAVAILABLE`. 입력 오류는 `400 INVALID_REQUEST`(`image`, `mediaType`)다.
- 목표 규칙: 목표는 달마다 따로 정하며 다음 달로 이어지지 않는다. `{month}`는 예산과 같이 2000-01부터 서울 기준 현재 월까지만 받는다. `{category}`는 7개 값(대소문자는 지출 생성과 같다)이다. PUT 검사 순서는 본문 → `month` → `category` → 예산 존재 → 합계 한도이며, 그 달 예산이 없으면 409 `BUDGET_REQUIRED`, `(다른 카테고리 목표 합) + amount > 예산`이면 409 `CATEGORY_GOALS_EXCEED_BUDGET`(합이 예산과 같으면 허용, 행은 바뀌지 않음)이다. 이 규칙은 하나뿐이어서 예산이 이미 목표 합보다 낮은 상태에서 목표를 줄이는 PUT도 결과 합이 예산을 넘으면 막고, 목표 삭제나 예산 증액으로 푼다. 예산을 목표 합보다 낮추는 것은 허용하며 이때 목표 GET이 `goalsExceedBudget: true`를 내려 앱이 알린다. 합계 한도는 절대 불변식이 아니라 입력 가드다. 목표 PUT은 예산 행을 잠그지 않고 예산·목표를 읽어 검사한 뒤 upsert하므로, 같은 사용자·월의 동시 PUT이 함께 통과하면 목표 합이 예산을 넘을 수 있다. 이 상태는 예산을 낮춘 경우와 같이 GET의 `goalsExceedBudget: true`로 드러나고 목표 삭제나 예산 증액으로 푼다. DELETE는 예산이 없어도 400·409 없이 204이며 다른 사용자의 행은 건드리지 않는다. 펫 상태는 카테고리 목표와 무관하게 전체 예산 기준이다.
- 지출 목록의 입력 검증 순서는 `month` → `limit` → `category` → `date` → `cursor`다. `date`가 있으면 조회 범위를 그날로 좁히며 정렬·`limit`·커서 규칙은 그대로다.
- 성공 응답은 지출 생성 201(같은 `Idempotency-Key` 재시도는 200), 조회·수정 200, 지출 삭제·로그아웃·탈퇴 204다. 예산 PUT과 목표 PUT은 생성·변경 모두 200이며 목표 삭제는 204다.

## 9. 캐시 실험

1. PostgreSQL의 `expenses`를 원본으로 두고, 사용자·월 날짜 범위의 합계를 **DB 조회만으로 먼저 정확하게 구현**한다. 홈·통계가 같은 계산 규칙을 쓴다.
2. 실제 조회 성능을 측정한 뒤 **월별 지출 합계만** 캐시하는 실험을 한다. 홈 응답 전체나 펫 상태는 캐시하지 않는다.
3. 지출 생성·수정·삭제의 DB 변경이 확정된 뒤 영향받은 사용자·월의 캐시를 무효화한다. 날짜가 월을 넘으면 두 월 모두 무효화한다. 예산 변경은 월 지출 합계 캐시를 지울 필요가 없다.
4. 캐시 장애 시 DB 조회로 동작한다. 성능 개선과 동시 변경 시 최신성을 검증한 후 출시 적용 여부를 결정한다. 캐시는 출시 필수 조건이 아니다. 제품·TTL·키 포맷은 실험 단계에서 정한다.
5. 저장된 월 집계 테이블, 스냅샷, 비동기 이벤트 집계, 월 전환 배치는 현재 MVP에 포함하지 않는다.

## 10. 수용 기준

1. 신규 사용자는 펫과 현재 월 예산을 확정해야 홈에 들어간다. 새 달에는 이전 예산이 제안되지만 확인 전에는 저장되지 않는다.
2. 예산 100,000원일 때 지출 합계 0원·30,000원은 `STABLE`, 50,000원은 `CAUTION`, 80,000원은 `WARNING`, 100,000원·110,000원은 `BUDGET_REACHED`다. 110,000원의 `budgetBalanceAmount`는 -10,000원이다.
3. 실제 사용률 49.99%는 49.9%·안정으로 표시한다. 정확히 50%·80%·100%의 상태가 경계 정의와 일치한다.
4. 지출의 생성·수정·삭제와 현재 월 예산 변경 뒤 홈·통계 값이 일치한다. 과거 월 예산 변경은 그 달 통계에만 반영되고 홈·인사이트에는 영향이 없다. 날짜를 월 사이로 이동하면 두 월이 갱신된다. 과거 월에는 펫이 없다.
5. 메모 삭제 후 목록에는 카테고리가 제목으로 보인다. 카테고리 미선택 지출 생성은 `OTHER`로 저장되며 지출 수정의 `category: null`은 거부된다.
6. 커서 목록은 날짜·ID 역순으로 이어지고 마지막 페이지에서 `nextCursor: null`을 반환한다. 다른 사용자의 지출 접근과 잘못된 커서를 거부한다.
7. 새 기기 로그인·로그아웃·탈퇴 후 이전 액세스·리프레시 토큰이 거부된다. 탈퇴 도중 오류가 나면 사용자·지출·예산·목표 삭제가 함께 롤백된다.
8. 캐시 실험 시 사용자·월 값이 섞이지 않고 무효화·장애 상황에서도 DB 원본과 일치한다.

## 11. 후속 결정

| 항목 | 지금 남겨두는 이유 |
|---|---|
| 앱인토스 로그인 | 앱인토스 미니앱은 토스 로그인만 허용한다(2026-10-16 확인, [토스 로그인 소개](https://developers-apps-in-toss.toss.im/login/intro.html)). 공급자 TOSS(인가 코드 교환·mTLS)는 구현했다(F-M01, 런북 6-3절). 토스 연결 끊기 콜백은 아직 없다. 카카오·구글·Apple은 스토어 앱용이다. |
| 캐시의 출시 적용과 구현 제품 | 2026-11-02 실험에서 **비채택**했다. DB 왕복 약 2ms에서 홈·통계 p95(3회 중앙값)가 모두 50ms 이하라 캐시 없이 충분하다([2026-11-02 실험 결과](../perf/results/2026-11-02-cache-experiment.md)). 실제 배포 환경에서 왕복이 5ms 안팎이면 홈이 50ms를 넘을 수 있어 배포 후 다시 측정해 판단한다. |

위 두 항목 이외에 암호학적 토큰 형식, 커서 인코딩, 통계의 동률 처리 구현 등은 이 문서의 **관찰 가능한 계약을 지키는 범위에서** 상세 기술 문서와 구현 단계에서 정한다.
