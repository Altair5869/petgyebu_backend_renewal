# 성능 기준선 측정

DB 원본 조회로 구현한 홈·통계·목록·지출 생성 API의 기준선을 잰다. 월 합계 캐시 등 개선 실험은 이 기준선과 비교한다(`docs/00-renewal-development-guide.md` 캐시 절).

| 파일 | 내용 |
| --- | --- |
| `seed.sql` | 측정용 사용자·예산·지출 생성. 등급별 월 지출 건수: normal 30, mid 100, heavy 300 |
| `explain.sql` | Repository `@Query`와 같은 쿼리의 `EXPLAIN (ANALYZE, BUFFERS)` |
| `k6/baseline.js` | 엔드포인트별·혼합 부하 측정(워밍업 10초 + 측정 30초, VU 20) |
| `stats-run.sh` | k6 한 번과 그 전후 `pg_stat_statements` calls 차이를 함께 저장(요청당 DB 문장 수) |
| `stats-cache-app.sh` | 통계 캐시를 켠 앱을 측정 DB·Redis 프록시에 붙여 실행 |
| `stats-cache-evict-check.sh` | 지출 추가·삭제 뒤 캐시 키 삭제·재계산·값 복원 확인 |
| `stats-cache-load.sh` | 캐시 버전 측정(매 실행 전 Redis 비움, hits/misses·DB·Redis 지연 기록) |
| `seed-memos.sql` | `seed.sql` 뒤에 지출의 약 70%에 한국어 메모(주제 7개)를 덮어쓰고 `perf_memo_tag`(측정 DB 전용)에 주제를 남김. `search_outbox`도 비움 |
| `search/queries.tsv` | 검색 질의 21개(`query<TAB>meaning_tag`, 뜻 정답이 없으면 `-`) |
| `search-app.sh` | 메모 검색 실험 앱(postgres\|elasticsearch)을 측정 DB·ES 프록시에 붙여 실행. 통계 캐시는 끔, `PORT`로 포트 변경 |
| `search-quality.sh` | 질의별 found/missed/wrong 표(뜻·글자 기준)를 md로 저장 |
| `search-lag.sh` | 쓰기 → 검색에 보일 때까지의 색인 지연 p50·p95·max |
| `search-load.sh` | 엔진 하나의 검색 속도(3라운드 × 지연 0·2ms × common·rare)·쓰기 비용(`create` 3회, 실행마다 만든 지출·아웃박스 행 삭제. ES 문서는 남으므로 ES 모드는 다시 띄우면 재색인된다) 측정 |
| `search-outage.sh` | ES 중지 중 쓰기 → 재시작 뒤 따라잡는 시간, DB·ES 차이 건수 |
| `results/` | 측정 결과 기록 |

## 절차

측정 전용 DB에서만 실행한다. `seed.sql`은 `expenses`, `category_goals`, `photo_scan_usage`, `monthly_budgets`, `users` 다섯 테이블을 `TRUNCATE`하고 `users`, `monthly_budgets`, `expenses`만 채운다(`category_goals`는 비워 둔다).

```sh
# 1. 측정용 PostgreSQL. 데이터는 tmpfs에만 두고 지울 때는 항상 -v를 붙인다.
docker run -d --name petgyebu-perf-pg --shm-size=256m \
  --tmpfs /var/lib/postgresql/data:rw,size=512m \
  -e POSTGRES_USER=perf -e POSTGRES_PASSWORD=perf -e POSTGRES_DB=perf \
  -p 127.0.0.1:55432:5432 postgres:16

# 2. 가짜 로그인(ok:<id>) 앱을 측정 DB로 실행한다. Flyway가 스키마를 만든다.
#    PETGYEBU_JWT_SECRET 환경 변수가 필요하다.
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55432/perf \
SPRING_DATASOURCE_USERNAME=perf SPRING_DATASOURCE_PASSWORD=perf \
SPRING_DOCKER_COMPOSE_ENABLED=false SERVER_PORT=8090 \
./gradlew bootTestRun --no-daemon

# 3. Flyway 적용 후 시드
docker exec -i petgyebu-perf-pg psql -U perf -d perf -v users=1000 -v months=12 -f - < perf/seed.sql

# 4. 실행 계획 (uid 60: normal, 1: mid, 100: heavy / month_offset 0: 이번 달, -6: 여섯 달 전)
docker exec -i petgyebu-perf-pg psql -U perf -d perf -v uid=100 -v month_offset=0 -f - < perf/explain.sql

# 5. 부하. create와 mixed는 지출을 추가하므로 마지막에 돌리거나 다시 시드한 뒤 돌린다.
#    사용자별 월 지출 상한(1,000건)에 닿으면 생성이 409로 바뀌어 거절 경로를 재게 되므로, 길게 돌릴 때는 USERS를 늘린다.
k6 run -e TIER=normal -e ENDPOINT=home --summary-export out.json perf/k6/baseline.js
#    summary의 setup_data에는 액세스 토큰이 있다. 저장소에 넣기 전에 지운다.
jq 'del(.setup_data)' out.json > perf/results/<날짜>/k6/normal_home.json

# 6. 정리
docker rm -f -v petgyebu-perf-pg
```

시드 규모는 디스크·메모리에 맞춰 `users`, `months`로 정한다. 사용자 1,000명 × 12개월은 지출 46.8만 건, `expenses` 83MB다. 1,000명 규모는 tmpfs를 2g, `--shm-size`를 1g로 늘린다. 메모리가 부족하면 200명 × 12개월로 줄이고 k6에 `-e USERS=200 -e VUS=10`을 넘긴다(heavy는 uid 100, 200 두 명).

## DB 왕복 지연 주입

출시 환경(Cloud Run → DB)처럼 요청마다 DB까지 네트워크 왕복이 있는 상황은 `perf/latency.sh`로 흉내 낸다. 측정 DB(`pg_stat_statements` 포함)와 통계 캐시 실험용 Redis(`redis:7-alpine`) 앞에 toxiproxy(`ghcr.io/shopify/toxiproxy:2.12.0`)를 두고 앱을 프록시 포트로 연결한다. `set`은 두 프록시에 같은 지연을 건다. 이 스크립트가 위 절차 1번 대신 DB를 띄운다.

```sh
perf/latency.sh up            # DB 127.0.0.1:55432(프록시 55433), Redis 127.0.0.1:56380(프록시 56379)
perf/latency.sh set 1         # toxic 지연(ms). 0이면 제거

# 실제 증가분 확인(로컬 psql이 없어도 된다). 매 측정 세션 시작 때 한 번 한다.
docker run --rm --network petgyebu-perf -e PGPASSWORD=perf postgres:16 \
  psql -h petgyebu-perf-proxy -p 55433 -U perf -d perf -c '\timing on' -c 'select 1' -c 'select 1' -c 'select 1'

# 앱은 프록시로 연결하고 힙을 제한한다.
JAVA_TOOL_OPTIONS=-Xmx512m \
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55433/perf \
SPRING_DATASOURCE_USERNAME=perf SPRING_DATASOURCE_PASSWORD=perf \
SPRING_DOCKER_COMPOSE_ENABLED=false SERVER_PORT=8090 \
./gradlew bootTestRun --no-daemon
# 통계 캐시 실험은 위 환경 변수에 SPRING_DATA_REDIS_HOST=127.0.0.1 SPRING_DATA_REDIS_PORT=56379 PETGYEBU_STATS_CACHE_ENABLED=true를 더한다.

# 시드는 앱이 뜬 뒤(Flyway 적용 후) DB 컨테이너에 직접 넣는다.
docker exec -i petgyebu-perf-pg psql -U perf -d perf -v users=200 -v months=12 -f - < perf/seed.sql

perf/latency.sh down          # 컨테이너·네트워크를 볼륨까지 지운다
```

- toxiproxy 지연은 정수 ms이고 Docker Desktop(macOS)에서는 타이머 오차가 더해진다. 2026-11-02 보정값(`select 1` 8회 중앙값, 지연 없음 약 0.2ms): `set 1` → 약 2.0ms, `set 2` → 약 3.9ms, `set 4` → 약 5.3ms, `set 5` → 약 6.0ms. 그래서 왕복 약 2ms는 `set 1`, 약 5ms는 `set 4`로 잡고, 결과에는 설정값이 아니라 확인한 증가분을 적는다.
- 요청당 DB 문장 수: `docker exec petgyebu-perf-pg psql -U perf -d perf -c 'select pg_stat_statements_reset()'` → k6 한 시나리오 → `select calls, query from pg_stat_statements order by calls desc`. `track_utility=on`이라 `BEGIN`·`COMMIT`·`SET`도 센다. 문장 수는 왕복 수의 근사다(드라이버가 여러 문장을 한 번에 보내면 왕복이 더 적을 수 있다).

## 월별 통계 캐시 비교

Redis 등 통계 캐시 실험은 [2026-12-17 기준선](results/2026-12-17-stats-before-redis.md)의 "재현 방법"을 그대로 돌려 비교한다. `stats-run.sh`는 측정 전 `pg_stat_statements`를 `perf_stmt_before` 테이블에 복사하고 실행 뒤 calls 차이를 `<이름>.statements.txt`로 남긴다. `ENDPOINT=stats_mixed`는 요청마다 로그인한 사용자 중 하나와 최근 `MONTHS`(기본 12)개월 중 하나를 무작위로 고르고, `TIER=all`은 등급과 관계없이 사용자를 고른다.

Redis 캐시 결과는 [2026-12-21](results/2026-12-21-stats-redis.md)이다. 캐시 실험은 실행마다 `redis-cli FLUSHALL`·`CONFIG RESETSTAT`으로 빈 캐시에서 시작한다. 캐시 미스 수는 Redis `keyspace_misses`가 아니라 통계 문장의 calls 차이로 센다. Hash 키가 있으면 없는 월(필드)을 조회해도 Redis는 hit로 센다.

## 메모 검색 비교 (PostgreSQL pg_trgm vs Elasticsearch)

`latency.sh up`은 메모 검색 실험용 ES(`docker/elasticsearch/Dockerfile`로 빌드한 nori 포함 이미지, 호스트 59200, toxiproxy 프록시 59201)도 띄운다. 힙 512MB, `xpack.security.enabled=false`, `discovery.type=single-node`, `action.auto_create_index=false`다. `set`은 pg·redis·es 세 프록시에 같은 지연을 걸고 `down`은 ES 컨테이너도 지운다. 통계 캐시(Redis)는 이 실험에서 끈 채로 둔다. **시드는 한 번만 넣고** 엔진은 앱만 재시작해 바꾼다(R10). 그래야 두 엔진이 같은 데이터로 측정된다(`PETGYEBU_JWT_SECRET` 필요).

```sh
perf/latency.sh up
perf/search-app.sh postgres          # 터미널 하나를 차지한다. Flyway가 스키마를 만든다. 시드를 넣은 뒤 끈다
docker exec -i petgyebu-perf-pg psql -U perf -d perf -v users=200 -v months=12 -f - < perf/seed.sql
docker exec -i petgyebu-perf-pg psql -U perf -d perf -f - < perf/seed-memos.sql

# 엔진별 측정(앱만 바꿔 띄운다). 아래 두 줄은 postgres 모드 예. ES 모드는 perf/search-app.sh elasticsearch로 띄우면
# 시작 때 전체 재색인하므로 시드 뒤에 반드시 한 번 껐다 켠다.
perf/search-quality.sh 100 /tmp/quality-pg.md postgres
k6 run -e ENDPOINT=search -e Q_SET=common -e TIER=normal perf/k6/baseline.js

# ES 모드로 앱 재시작 후
perf/search-quality.sh 100 /tmp/quality-es.md elasticsearch
perf/search-lag.sh 50                # ES 모드 전용
perf/search-outage.sh 100            # ES 모드 전용. PASS = 차이 0건·모든 응답 2xx
k6 run -e ENDPOINT=search -e Q_SET=common -e TIER=normal perf/k6/baseline.js
perf/latency.sh down
```

- 시드는 앱이 뜬 뒤(Flyway 적용 후) 넣는다. `seed-memos.sql`은 `seed.sql` 뒤에 실행하며, 단독으로 다시 돌리면 이전 태그의 메모를 먼저 지우고 다시 입힌다. 시드 데이터를 바꾸면 두 엔진 모두 다시 측정한다.
- `search-quality.sh`는 질의마다 받은 ID 수·고유 수를 API `totalCount`와 비교해 CHECK 열에 쓰고, FAIL이 있으면 비정상 종료한다.
- k6 `TOKEN_PICK=random`은 요청마다 사용자를 무작위로 고른다. 기본(VU마다 토큰 고정)으로 `create`를 오래 돌리면 소수 사용자가 월 상한(1,000건)에 닿아 409를 잰다.
- `search` 액션의 `Q_SET`: `common`은 뜻 정답이 있는 주제어, `rare`는 `meaning_tag`가 `-`인 부분 문자열·어미·주제 밖 단어다.
- 다른 프로세스가 8090을 쓰고 있으면 앱과 스크립트에 `PORT=8091`을 같이 준다(k6는 `-e BASE_URL=http://localhost:8091/api/v1`).
- 측정 중에는 ES 클라이언트의 `tracer` 로거를 TRACE로 켜지 않는다. 요청 본문(검색어 포함)을 로그에 남긴다.
- `search-lag.sh`는 50ms 간격 조회와 `perl` 타이머를 쓰므로 값에 조회 시간이 포함된다. 기본 워커 폴링 주기는 1초다(`PETGYEBU_SEARCH_POLL_INTERVAL`).
- `search-outage.sh`는 ES 컨테이너를 `docker stop`/`start`하고 사용자 한 명(`UID_`, 기본 100)의 DB·ES (id, memo)를 비교한다.
