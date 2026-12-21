# 2026-12-21 Redis 월별 통계 캐시 측정 (실험)

> **캐시를 켜면 `GET /api/v1/months/{month}/stats`가 요청 1건당 PostgreSQL 문장을 3개에서 약 1개(인증)로 줄인다.** 3회 중앙값 p95는 같은 사용자·같은 달 반복 3.57ms(지연 없음)·10.60ms(왕복 약 2ms), 여러 사용자·여러 달 섞기 3.93ms·10.33ms다. [기준선](2026-12-17-stats-before-redis.md)은 각각 11.12·13.52·4.86·11.26ms였다. 12회 모두 실패율 0%다.

목적: [2026-12-17 기준선](2026-12-17-stats-before-redis.md)과 같은 조건으로 `experiment/redis-stats-cache`의 캐시 버전을 측정해 비교한다.
원본 출력: `2026-12-21-stats-redis/k6/`(기준선과 같은 형식), `redis/<이름>.txt`(실행 뒤 `keyspace_hits`·`keyspace_misses`), `latency/calibration.txt`(DB·Redis 지연 확인, 라운드별 load average)

## 설계 문서와 다른 점

`docs/00-renewal-development-guide.md` §9와 `docs/09-db-design.md`는 "사용자·월별 **지출 합계만** 캐시하고 예산 변경은 캐시를 지우지 않는다"고 정한다. 이 실험은 그와 달리 **통계 응답 전체**(합계·건수·카테고리 분해·예산 사용)를 캐시하고, 예산을 바꿀 때도 사용자 캐시를 지운다.
- 이유: 비교 대상이 통계 API 한 개의 요청 경로다. 합계만 캐시해도 카테고리 분해에 같은 지출 행 조회가 필요하고 예산 조회도 남는다. 그러면 요청당 문장은 3개 그대로다.
- 무효화는 월 단위가 아니라 사용자 단위다. 수정·삭제는 어느 월이 바뀌었는지 알려면 이전 값을 읽어야 하므로 사용자 Hash를 통째로 지운다.
- 이 브랜치는 실험용이라 develop에 병합하지 않는다. 그래서 위 문서 계약과 §11의 "2026-11-02 비채택" 판단은 바꾸지 않았다. 채택하려면 두 문서를 함께 고친다.

## 환경

- 기준선과 같은 장비·도구(Apple M2 16GB, 앱·k6·Docker 한 장비, k6 v2.3.0, Java 25).
- 코드: `a74d2f7` + Redis 캐시 변경(커밋 전 작업 트리). `PETGYEBU_STATS_CACHE_ENABLED=true`, TTL 10분, 사용자별 Hash `stats:{userId}`(필드 = 월), 쓰기 커밋 뒤 삭제, Redis 오류 시 DB로 응답.
- 측정 DB·Redis: `perf/latency.sh up`. 앱은 DB(55433)와 Redis(56379) 모두 toxiproxy를 거친다. `set 1`이면 둘 다 왕복 약 2ms가 늘어난다.
- 데이터: 기준선과 같은 `perf/seed.sql users=200 months=12`(이번 달은 21일까지). uid 100 `2026-12`는 300건·7,484,000원으로 기준선과 같다.

## 부하 조건

- 기준선과 같다. VU 10, 워밍업 10초 + 측정 30초, same(`stats_current`, uid 100) / mixed(`stats_mixed`, 200명 × 12개월).
- **추가:** 매 실행 전에 Redis `FLUSHALL`·`CONFIG RESETSTAT`을 한다. 모든 실행이 빈 캐시에서 시작해 워밍업 중에 캐시를 채운다.
- 지연 확인(`select 1` 8회 중앙값 / Redis `--latency` 3초 평균)

| 설정 | r1 | r2 | r3 |
| --- | --- | --- | --- |
| `set 0` | DB 0.17ms / Redis 0.54ms | 0.18 / 0.51 | 0.15 / 0.53 |
| `set 1`(이하 "2ms") | DB 1.99ms / Redis 2.51ms | 1.98 / 2.36 | 1.92 / 3.37 |

- Redis 값은 `redis-cli`를 별도 컨테이너에서 실행해 잰 값이라 앱이 겪는 왕복보다 약간 크다. r3의 Redis 최대값 42ms는 한 번 튄 값이다.
- 장비 부하(load average 1분값)는 라운드 시작 때 6.06, 8.73, 11.28, 끝에 11.56이었다. 기준선(2.66 → 10.20)보다 시작이 높다.

## HTTP 결과 (`http_req_duration{phase:measure}`, ms)

| 시나리오 | 지연 | p95 r1 / r2 / r3 | **p95 중앙값** (기준선) | p50 중앙값 (기준선) | 측정 구간 요청 수 r1 / r2 / r3 | 오류율 |
| --- | --- | --- | ---: | ---: | --- | ---: |
| same | 0 | 3.57 / 2.69 / 4.41 | **3.57** (11.12) | 1.80 (6.79) | 138,567 / 164,133 / 119,887 | 0% |
| mixed | 0 | 3.93 / 3.25 / 6.18 | **3.93** (4.86) | 1.93 (3.37) | 127,974 / 137,421 / 78,478 | 0% |
| same | 2ms | 12.74 / 10.60 / 10.02 | **10.60** (13.52) | 6.55 (10.24) | 38,512 / 42,282 / 43,494 | 0% |
| mixed | 2ms | 10.42 / 10.32 / 10.33 | **10.33** (11.26) | 6.50 (7.81) | 42,668 / 42,641 / 42,813 | 0% |

- **지연 없음 same에서 효과가 가장 컸다.** p95 11.12 → 3.57ms, 측정 구간 처리량은 기준선 약 4만 건에서 약 14만 건(약 3.5배)이 됐다. 기준선의 same는 요청마다 300행을 읽고 집계했지만, 캐시는 계산된 결과 JSON 한 개를 읽는다.
- **지연 2ms에서는 효과가 작다.** 캐시 적중 요청도 DB 왕복 1번(인증)과 Redis 왕복 1번을 거친다. 기준선의 DB 왕복 3번이 왕복 2번으로 줄어든 셈이다. p50이 mixed −1.31ms, same −3.69ms 줄었다. same가 더 줄어든 이유는 300행 전송·집계까지 함께 빠졌기 때문으로 본다(분리 측정은 하지 않았다).
- mixed 0ms r3는 요청 수가 줄고 p95가 올랐다. 기준선과 같은 현상이고, 장비 부하가 가장 높을 때였다. 판정은 3회 중앙값으로 한다.

## 요청당 DB 문장과 캐시 적중

| 시나리오 | 통계 문장 calls 차이 (지출·예산 각각) r1 / r2 / r3 | 요청당 문장 (기준선 3) |
| --- | --- | ---: |
| same 0ms·2ms | 10 / 10 / 10 (모든 실행) | 1.0001 ~ 1.0004 |
| mixed 0ms | 2,413 / 2,410 / 2,404 | 1.026 ~ 1.054 |
| mixed 2ms | 2,405 / 2,406 / 2,407 | 1.086 ~ 1.088 |

- 계산은 기준선과 같다: (인증 + 통계 문장 calls 차이) ÷ k6 `checks` 통과 수. 인증 문장 calls 차이는 12회 모두 `checks` 통과 수와 같았다.
- **same의 10번:** 빈 캐시에서 VU 10개가 동시에 첫 요청을 보내 10개 모두 미스가 났다(캐시 스탬피드). 이후는 전부 적중이다. 사용자 1명·VU 10개라 영향은 10번에 그쳤다.
- **mixed의 약 2,400번:** 사용자 200명 × 12개월 = 2,400개 조합을 처음 채운 횟수와 동시 미스 몇 건이다. 매 실행이 빈 캐시에서 시작하므로 이 미스는 워밍업·측정 구간 모두에 걸쳐 생긴다. 요청 수가 적은 2ms 실행에서는 요청당 문장이 더 커 보인다. 모든 조합이 채워진 뒤에는 요청당 1문장이다.
- **Redis `keyspace_misses`는 실제 미스 수가 아니다.** mixed에서 약 205로 나왔지만 DB 통계 조회는 약 2,400번이었다. Redis는 Hash **키**가 있으면 `HGET`의 필드가 없어도 hit로 센다. 그래서 키 미스(사용자 200명 + 동시 미스)만 잡힌다. 이 구조에서는 DB calls 차이로 미스를 센다.

## 재현 방법

기준선의 재현 방법 1~3단계와 같다. 다른 점은 다음과 같다.
- 앱 실행에 `SPRING_DATA_REDIS_HOST=127.0.0.1 SPRING_DATA_REDIS_PORT=56379 PETGYEBU_STATS_CACHE_ENABLED=true`를 더한다.
- 시드는 앱이 뜬 뒤(Flyway 적용 후) 넣는다.
- 4단계의 `stats-run.sh` 호출마다 바로 앞에서 Redis를 비운다.

```sh
O=perf/results/<날짜>-stats-redis
for r in 1 2 3; do
  for ms in 0 1; do
    perf/latency.sh set $ms
    lbl=$([ $ms = 0 ] && echo 0ms || echo 2ms)
    for s in "same -e ENDPOINT=stats_current -e TIER=heavy -e LOGIN_USERS=1" \
             "mixed -e ENDPOINT=stats_mixed -e TIER=all -e LOGIN_USERS=200"; do
      set -- $s; name=$1_${lbl}_r$r; shift
      docker exec petgyebu-perf-redis redis-cli FLUSHALL
      docker exec petgyebu-perf-redis redis-cli CONFIG RESETSTAT
      perf/stats-run.sh $O/k6 $name "$@"
      docker exec petgyebu-perf-redis redis-cli INFO stats | grep -E '^keyspace_(hits|misses)' > $O/redis/$name.txt
    done
  done
done
```

## 확인하지 않은 것

- 기준선과 같은 한계가 있다. 단일 장비이고 실제 Cloud Run·관리형 Redis 환경이 아니다.
- 쓰기와 섞인 부하. 무효화가 자주 일어나면 적중률이 떨어진다. 무효화 자체는 API로 지출을 추가·삭제해 확인했다(키 삭제 → 재계산 → 값 일치).
- 캐시가 꽉 찬 상태(워밍업 뒤 전 조합 적중)만 따로 측정하지는 않았다. mixed는 실행마다 빈 캐시에서 시작한다.
- 스탬피드 방지(잠금·single-flight). 이번 결과로는 필요성이 보이지 않아 넣지 않았다.
- Redis가 연결은 받지만 응답하지 않는 장애. 읽기·쓰기 타임아웃이 200ms라 캐시 미스인 통계 요청은 최대 약 400ms(조회 + 저장), 쓰기 요청은 약 200ms(삭제) 늘어날 수 있다. 서킷 브레이커는 없다. 테스트(`StatsCacheRedisDownApiTests`)는 연결이 바로 거절되는 경우만 다룬다.
- Redis 7 미만. 저장 스크립트의 `EXPIRE ... NX`는 Redis 7부터 지원한다. 6.x에서는 HSET만 적용되고 TTL 없는 키가 남는다. compose와 측정은 `redis:7-alpine`이다.
- 동시 쓰기·읽기가 겹칠 때 DB 원본과의 일치(문서 §5 요구). DB를 읽은 뒤 저장하기 전에 쓰기와 삭제가 끼어들면 옛 값이 TTL(10분)까지 남는다(`StatsCache` shortcut 주석). 탈퇴가 끼어들면 탈퇴한 사용자의 통계가 TTL까지 Redis에 남는다(세션 확인이 401이라 조회는 안 된다). 손상된 캐시 값을 읽었을 때 DB로 대체되는 경로도 테스트하지 않았다.
