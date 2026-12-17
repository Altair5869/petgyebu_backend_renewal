# 2026-12-17 Redis 도입 전 월별 통계 API 기준선

> **`GET /api/v1/months/{month}/stats`는 성공 요청 1건당 PostgreSQL 문장 3개를 실행한다(인증 1 + 통계 2).** 3회 중앙값 p95는 같은 사용자·같은 달 반복 11.12ms(지연 없음)·13.52ms(DB 왕복 약 2ms), 여러 사용자·여러 달 섞기 4.86ms·11.26ms다. 12회 모두 실패율 0%다.

목적: Redis 캐시를 붙이기 전 기준선. Redis 버전은 아래 [재현 방법](#재현-방법)을 그대로 다시 돌려 이 표와 비교한다.
원본 출력: `2026-12-17-stats-before-redis/k6/`(`<이름>.json` k6 summary·`setup_data` 제거, `<이름>.statements.txt` 측정 전후 `pg_stat_statements` calls 차이), `latency/calibration.txt`(지연 확인)

## 환경

- Apple M2, 메모리 16GB. 앱·k6·Docker(측정 DB, toxiproxy)가 한 장비에서 돈다. Docker Desktop 28.5.1, k6 v2.3.0, Java 25.
- 코드: develop `5c614a6` + 이번 측정 도구 변경(`perf/`만, 앱 코드 변경 없음).
- 앱: `./gradlew bootTestRun`(가짜 로그인), `-Xmx512m`, 포트 8090, DB는 toxiproxy(55433)를 거쳐 연결.
- 측정 DB: `perf/latency.sh up`(PostgreSQL 16, tmpfs, `pg_stat_statements`, `track_utility=on`). 개발·운영 DB는 쓰지 않았다.

## 데이터

`perf/seed.sql`, `users=200 months=12`(2026-01 ~ 2026-12, 이번 달은 17일까지).

| 항목 | 값 |
| --- | --- |
| 사용자 | 200명 (heavy uid 100·200, mid uid 1–9·101–109, 나머지 normal) |
| 월 예산 | 2,400행 (사용자 × 12개월) |
| 지출 | 93,600행, `expenses` 17MB |
| 사용자·월당 지출 | normal 30건(적은 달), mid 100건, heavy 300건(많은 달). 월 상한 1,000건 이내 |

단건 확인(부하 전, 사용자가 직접 실행): uid 100, `2026-12` → HTTP 200, `expenseCount` 300·`spentAmount` 7,484,000·`budgetAmount` 700,000이 DB 직접 집계와 같았다. 카테고리 건수 합 300, 금액 합 7,484,000.

## 부하 조건

- k6 `perf/k6/baseline.js`, VU 10 `constant-vus`, 워밍업 10초 후 측정 30초. 지연·p95는 측정 구간(`phase:measure`)만 집계한다.
- 시나리오
  - **same**(같은 사용자·같은 달 반복): `ENDPOINT=stats_current TIER=heavy LOGIN_USERS=1` → uid 100, 이번 달(300건)만 조회.
  - **mixed**(여러 사용자·여러 달 섞기): `ENDPOINT=stats_mixed TIER=all LOGIN_USERS=200` → 요청마다 200명 중 1명, 최근 12개월 중 1개월을 무작위로 고른다. 사용자 구성상 요청당 평균 약 39건.
- DB 왕복 지연(`perf/latency.sh set`, `select 1` 8회 중앙값)

| 설정 | r1 | r2 | r3 |
| --- | ---: | ---: | ---: |
| `set 0`(지연 없음, 프록시만) | 0.30ms | 0.22ms | 0.17ms |
| `set 1`(이하 "2ms") | 1.94ms | 1.91ms | 2.00ms |

- 순서: 라운드마다 `set 0` same → mixed → `set 1` same → mixed. 장비 부하(load average 1분값)는 라운드 시작 때 2.66, 6.49, 9.03, 끝에 10.20이었다.

## HTTP 결과 (`http_req_duration{phase:measure}`, ms)

| 시나리오 | 지연 | p95 r1 / r2 / r3 | **p95 중앙값** | p50 중앙값 | 측정 구간 요청 수 r1 / r2 / r3 | 오류율 |
| --- | --- | --- | ---: | ---: | --- | ---: |
| same | 0 | 11.47 / 9.67 / 11.12 | **11.12** | 6.79 | 39,926 / 44,967 / 36,785 | 0% |
| mixed | 0 | 4.54 / 4.86 / 6.04 | **4.86** | 3.37 | 92,730 / 83,650 / 69,593 | 0% |
| same | 2ms | 12.17 / 14.53 / 13.52 | **13.52** | 10.24 | 31,847 / 26,023 / 28,295 | 0% |
| mixed | 2ms | 11.26 / 11.02 / 11.52 | **11.26** | 7.81 | 36,877 / 37,467 / 36,533 | 0% |

- same가 mixed보다 느리다. same는 요청마다 300행을 읽고 직렬화하지만 mixed는 평균 약 39행이다. 두 시나리오는 "캐시 적중 가능성"과 함께 "요청당 데이터 양"도 다르다. Redis 비교는 같은 시나리오끼리만 한다.
- 지연 2ms를 넣으면 p50이 same +3.45ms, mixed +4.44ms 늘었다. 요청당 DB 왕복 3개 × `select 1` 증가분 약 1.7ms = 약 5.1ms보다 작다. 원인은 분리하지 않았다(지연 없는 조건이 장비 경합을 더 많이 받았을 가능성 등).
- mixed 0ms는 라운드가 진행될수록 요청 수가 줄고 p95가 올랐다(장비 부하 상승과 같은 방향). 판정은 3회 중앙값으로 한다.

## 요청당 DB 문장 (`pg_stat_statements` calls 차이)

`perf/stats-run.sh`가 k6 실행 직전에 `pg_stat_statements`의 `(userid, dbid, queryid, calls)`를 `perf_stmt_before` 테이블로 복사하고, 실행 직후 같은 키로 조인해 `calls` 차이를 남긴다. 측정 창은 k6 실행 전체(setup 로그인 + 워밍업 + 측정)다.

예: `same_0ms_r1`(k6 `checks` 통과 50,221건)

| 구분 | 문장 | calls 차이 |
| --- | --- | ---: |
| 인증 | `SELECT EXISTS (SELECT $3 FROM users WHERE id = $1 AND active_session_id = $2)` | 50,221 |
| 통계 | `SELECT category, amount FROM expenses WHERE user_id = $1 AND expense_date >= $2 AND expense_date < $3` | 50,221 |
| 통계 | `SELECT * FROM monthly_budgets WHERE user_id = $1 AND budget_month = $2` | 50,221 |
| k6 setup 로그인 | `INSERT INTO users ... ON CONFLICT ... RETURNING id`, `UPDATE users SET active_session_id ...`, `BEGIN` | 각 1 (mixed는 각 200) |

- **계산**: 성공 요청당 문장 = (인증 문장 calls 차이 + 통계 문장 calls 차이) ÷ k6 `checks` 통과 수 = (50,221 + 50,221 + 50,221) ÷ 50,221 = **3**(인증 1 + 통계 2).
  - 분모를 측정 구간 요청 수가 아닌 `checks` 통과 수로 쓰는 이유: calls 차이가 워밍업까지 포함하고, `checks`는 setup 로그인을 빼고 기본 함수의 모든 요청(워밍업 + 측정)을 세기 때문이다. 실패 요청이 0건이므로 성공 수 = 전체 요청 수다.
  - 로그인 문장은 k6 setup에서 사용자 수만큼만 생기므로 요청당 계산에서 뺀다.
- 12회 모두 인증·통계 세 문장의 calls 차이가 그 회의 `checks` 통과 수와 정확히 같았다(`k6/*.statements.txt`).
- `COMMIT`은 이전 측정처럼 거의 잡히지 않았다(시험 실행에서 9회). 통계 조회는 트랜잭션 없이 실행된다(2026-11-03 읽기 전용 트랜잭션 제거).
- Redis로 통계 결과를 캐시해도 인증 문장(세션 확인)은 요청마다 남는다. 캐시 적중 시 기대값은 요청당 1문장이다.

## 재현 방법

```sh
# 1. 측정 DB + 지연 프록시
perf/latency.sh up

# 2. 앱(다른 터미널). PETGYEBU_JWT_SECRET 필요. DB는 프록시(55433)로 연결한다.
JAVA_TOOL_OPTIONS=-Xmx512m \
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55433/perf \
SPRING_DATASOURCE_USERNAME=perf SPRING_DATASOURCE_PASSWORD=perf \
SPRING_DOCKER_COMPOSE_ENABLED=false SERVER_PORT=8090 \
./gradlew bootTestRun --no-daemon

# 3. 시드(Flyway 적용 후)
docker exec -i petgyebu-perf-pg psql -U perf -d perf -v users=200 -v months=12 -f - < perf/seed.sql

# 4. 3라운드 × (지연 0, 2ms) × (same, mixed). 매 지연 설정 뒤 README의 select 1 확인으로 실제 증가분을 기록한다.
O=perf/results/<날짜>-stats-<이름>
for r in 1 2 3; do
  for ms in 0 1; do
    perf/latency.sh set $ms
    lbl=$([ $ms = 0 ] && echo 0ms || echo 2ms)
    perf/stats-run.sh $O/k6 same_${lbl}_r$r  -e ENDPOINT=stats_current -e TIER=heavy -e LOGIN_USERS=1
    perf/stats-run.sh $O/k6 mixed_${lbl}_r$r -e ENDPOINT=stats_mixed  -e TIER=all   -e LOGIN_USERS=200
  done
done

# 5. 정리
perf/latency.sh down
```

시드 날짜 범위는 실행일 기준 최근 12개월이고 이번 달은 오늘까지만 채운다. 다른 날 다시 돌리면 same의 이번 달 300건이 다른 일수에 나뉘지만 건수는 같다.

## 확인하지 않은 것

- 실제 Cloud Run·Supabase 환경, 다른 장비의 부하 발생기. 앱·k6·DB가 같은 M2를 나눠 쓴다.
- VU 수를 바꾼 처리량 한계, 더 큰 데이터(사용자 1,000명 이상).
- 쓰기(지출 생성·수정·삭제)와 섞인 부하. Redis 버전에서는 쓰기 후 캐시 무효화를 따로 확인해야 한다.
