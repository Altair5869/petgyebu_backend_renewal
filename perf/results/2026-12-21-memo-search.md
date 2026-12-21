# 2026-12-21 메모 검색 측정: PostgreSQL pg_trgm vs Elasticsearch (실험)

> **속도:** Elasticsearch(ES) 모드의 검색 p95(3회 중앙값)는 지연 0ms에서 15.14ms(common)와 14.30ms(rare)다. PostgreSQL 모드는 60.41ms와 69.57ms로 약 4~5배다. 요청당 DB 문장은 3개에서 1개(인증)로 줄었다. 다만 같은 장비의 부하가 커서(load average 11~18) PostgreSQL이 왜 느린지는 확정하지 못했다("해석").
>
> **품질:** 의미 기준 재현율은 두 엔진이 대체로 같다.
> - ES가 나은 경우: 띄어쓰기를 다르게 쓴 질의("고양이 사료" 0 → 67건)와 띄어 쓴 합성어("예방 접종").
> - ES가 못 찾는 경우: 독립된 합성어("병원비" 134 → 0건)와 한 글자 부분 문자열("료" 470 → 0건).
>
> **대가:**
> - 쓰기 p95가 14.43ms에서 23.04ms로 늘었고, 같은 시간의 쓰기 처리량은 줄었다(측정 구간 요청 수 28~37k → 16~24k). 아웃박스 기록이 추가되고 작업자가 같은 장비에서 돈다.
> - 검색 반영 지연이 생겼다(p50 957ms, p95 1,048ms).
> - ES가 꺼져 있던 동안의 쓰기는 ES를 켠 뒤 약 21.6초(ES 기동 약 20초 포함) 만에 모두 반영됐고, DB와의 차이는 0건이다.
> - 모든 실행에서 검색 실패율은 0%다.

목적: [설계 문서](../../docs/superpowers/specs/2026-12-21-memo-search-elasticsearch-design.md) 6절의 다섯 가지를 잰다.
- 검색 품질
- 응답 속도
- 검색 반영 지연
- 쓰기 비용
- ES 장애 뒤 따라잡기

원본 출력은 `2026-12-21-memo-search/` 아래에 있다.

| 파일 | 내용 |
| --- | --- |
| `quality-<엔진>.md`, `quality-<엔진>-uid10.md` | 품질 표. uid 100은 heavy, uid 10은 normal |
| `k6/<엔진>_<질의>_<지연>_r<N>.json` | k6 summary. 토큰(`setup_data`)은 지웠다 |
| `k6/<엔진>_<질의>_<지연>_r<N>.statements.txt` | `pg_stat_statements` calls 차이 |
| `k6/<엔진>_create_r<N>.*` | 쓰기 비용 |
| `latency/calibration.txt` | DB·ES 프록시 왕복, load average |
| `explain-postgres.txt` | PostgreSQL 실행 계획 |
| `lag-elasticsearch.txt` | 검색 반영 지연 |
| `outage-elasticsearch.txt` | ES 장애 뒤 따라잡기 |
| `pilot-k6/` | 등급별 1회 사전 측정(아래 "사전 측정") |

## 설계 문서와 다른 점

- **검색은 MVP 밖이다.**
  - 이 브랜치(`experiment/memo-search-es`)는 공부·포트폴리오용 실험이다. develop에 병합하지 않는다.
  - `docs/00`·`docs/09`의 API·DB 계약은 바꾸지 않았다.
  - `V5__memo_search_experiment.sql`(`pg_trgm`, `search_outbox`)도 이 브랜치에만 있다.
- **탈퇴 시 아웃박스 기록(R7).**
  - 설계(5-5절)는 "탈퇴는 아웃박스 행을 만들지 않는다"였다. 구현에서는 탈퇴 트랜잭션이 그 사용자의 모든 지출 ID를 아웃박스에 기록한다.
  - 이유: 작업자가 탈퇴 커밋 전에 지출을 읽고 커밋 뒤에 반영하면, 탈퇴한 사용자의 메모가 ES에 다시 생길 수 있다. 자동 보안 검토가 이 경합을 지적했다.
  - 커밋 뒤 `delete_by_query`는 빠른 정리 경로로 남겼다.
  - 대가: 지출이 많은 사용자(최대 약 1.2만 건)가 탈퇴하면 아웃박스 행이 그만큼 생긴다.
- **작업자는 클러스터 전체에서 하나만 돈다(R8).**
  - `SKIP LOCKED`만 쓰면 두 작업자가 같은 지출의 서로 다른 아웃박스 행을 동시에 처리할 수 있다. 그러면 늦게 끝난 쪽이 옛 메모를 덮어쓴다.
  - 그래서 `pg_try_advisory_xact_lock`으로 한 번에 하나만 실행한다.
  - 재색인도 같은 잠금을 잡는다(R9).
- **작업자는 밀린 행을 끝까지 처리한다(R12).** 한 주기에 100행만 처리하던 상한을 없앴다. 대기 행이 가득 찬 배치로 남아 있는 동안 계속 처리한다.
- **실패 로그 내용.** 설계와 전역 제약은 작업자 실패 로그에 지출 ID를 남긴다고 했다. 구현은 행 수와 예외 클래스만 남긴다. 메모·검색어는 어느 쪽에도 없다.

## 환경

- 장비·도구는 Redis 측정과 같다.
  - Apple M2 16GB 한 대에서 앱, k6, Docker가 모두 돈다.
  - k6 v2.3.0, Java 25.
- **코드:** `21ea054`에 측정 도구 변경 2개를 더했다. 둘 다 이 문서와 함께 커밋한다.
  - `perf/search-load.sh` 추가.
  - `perf/k6/baseline.js`에 `TOKEN_PICK=random` 추가.
- **Redis 통계 캐시:** 끔. `perf/search-app.sh`가 `PETGYEBU_STATS_CACHE_ENABLED`를 지운다.
- **측정 환경(`perf/latency.sh up`):**
  - PostgreSQL 16(tmpfs)과 ES 9.4.5 + `analysis-nori`를 쓴다.
  - ES는 힙 512MB, 단일 노드, 보안 끔, `action.auto_create_index=false`다.
  - 앱은 DB와 ES 모두 toxiproxy를 거친다.
- **분석기:** `nori_tokenizer`(decompound `mixed`)와 `lowercase`만 쓴다. 품사 필터(`nori_part_of_speech`)와 사용자 사전은 없다. 두 엔진 모두 조정하지 않은 상태로 비교한다.
- **질의:** ES는 `bool.filter term user_id` + `match memo operator=AND`, PostgreSQL은 `memo ILIKE '%q%'`다. 둘 다 날짜·ID 역순 정렬이고, 검색 한 번에 목록과 합계(건수·금액)를 함께 계산한다.
- **데이터:**
  - `perf/seed.sql users=200 months=12`를 쓴다. 지출은 93,600건이다.
  - 그 위에 `perf/seed-memos.sql`로 지출의 약 70%(65,287건)에 한국어 메모를 입혔다. 주제는 7개(사료, 간식, 병원, 예방접종, 모래, 장난감, 미용)이고, 주제마다 표현이 5~6개다.
  - 메모가 있는 지출은 모두 79,269건이다.
  - 시드는 한 번만 넣었고, 엔진은 앱 재시작으로만 바꿨다(R10). ES 모드는 시작할 때 전체를 재색인한다.
  - 측정은 2026-12-21 밤부터 12-22 새벽에 걸쳐 했다. 도중에 날짜가 바뀌었지만 지출 데이터는 같다.

## 조건

- **품질(`perf/search-quality.sh`):**
  - `perf/search/queries.tsv`의 질의 21개로 잰다. 정답은 두 가지다.
    - 의미 기준: `perf_memo_tag`의 주제.
    - 글자 기준: `memo ILIKE '%q%'`.
  - found(찾은 정답), missed(놓친 정답), wrong(정답이 아닌데 나온 것)을 센다.
  - 모든 페이지를 끝까지 받아 API `totalCount`와 비교한다(CHECK). 모든 표의 CHECK가 OK다.
- **속도(`perf/search-load.sh <dir> <엔진> search`):**
  - 3라운드 × 지연(`set 0`, `set 1` ≈ 2ms) × 질의 세트(common, rare)로 돌렸다.
  - normal 등급, VU 10, 워밍업 10초 + 측정 30초다.
  - common은 의미 정답이 있는 주제어 15개, rare는 부분 문자열·어미·주제 밖 단어 6개다.
- **쓰기 비용(`... create`):**
  - 지연 0에서 k6 `create`를 3회 돌렸다.
  - normal 150명에게 요청마다 사용자를 무작위로 배정했다(`TOKEN_PICK=random`). 실행이 끝날 때마다 만든 지출을 지웠다.
- **지연 확인(`latency/calibration.txt`):**
  - DB `select 1` 중앙값: `set 0` 0.16~0.55ms, `set 1` 1.95~2.02ms.
  - ES 프록시 `GET /` 중앙값: 2.7~6.7ms. 이 값은 `curl` 실행 비용을 포함한다.
  - `elasticsearch_create` 줄이 두 번 있다. 23:56은 실패한 첫 시도(아래 "확인하지 않은 것")이고, 23:59가 표에 쓴 재측정이다.
- **장비 부하:** load average 1분값이 측정 중 대부분 11~18이었다. 앱, k6, PostgreSQL, ES가 같은 장비에 있다. Redis 측정보다 높아서 라운드 간 편차가 크다(아래 PostgreSQL p95 33~71ms).
- **엔진 순서:** ES 모드를 먼저(23:47~), PostgreSQL 모드를 나중(00:47~)에 쟀다. PostgreSQL의 가장 좋은 값(common r1 p95 33.04ms)은 load 3.92에서 시작한 라운드다. 순서와 부하가 결과에 섞여 있다.

## 결과 1: 검색 품질

heavy 사용자 uid 100의 결과다(지출 3,600건, 메모 있는 지출 3,122건). normal 사용자 uid 10도 경향이 같다(`quality-*-uid10.md`).

### 의미 기준 (found / missed)

| 질의 | 정답 | PostgreSQL | ES | 차이의 원인 |
| --- | ---: | --- | --- | --- |
| 사료 | 372 | 372 / 0 | 372 / 0 | |
| 고양이사료 | 372 | 67 / 305 | 67 / 305 | 두 엔진 모두 "고양이사료"가 붙은 메모만 찾는다 |
| 고양이 사료 | 372 | **0** / 372 | **67** / 305 | ES는 띄어쓰기와 무관하게 [고양이, 사료]로 나눈다 |
| 사료를 | 372 | 80 / 292 | 80 / 292 | ES는 품사 필터가 없어 조사 '를'도 토큰으로 남는 것으로 보인다. AND라서 '를'까지 맞는 메모만 나온다(`_analyze`로는 확인하지 않았다) |
| 간식 | 344 | 344 / 0 | 344 / 0 | |
| 강아지간식 | 344 | 67 / 277 | 67 / 277 | |
| 병원 | 355 | 302 / 53 | 302 / 53 | 두 엔진 모두 "진료 받고 약 샀다"를 놓친다(동의어 없음) |
| 동물병원 | 355 | 45 / 310 | **104** / 251 | ES는 "동물 병원 검진"도 찾는다 |
| 병원비 | 355 | **134** / 221 | **0** / 355 | 아래 "병원비" 참고 |
| 예방접종 | 369 | 76 / 293 | **157** / 212 | ES는 "예방 접종 했어요"도 찾는다 |
| 접종 | 369 | 369 / 0 | 369 / 0 | |
| 모래 | 354 | 354 / 0 | 354 / 0 | |
| 고양이모래 | 354 | 74 / 280 | 74 / 280 | |
| 장난감 | 345 | 345 / 0 | 345 / 0 | |
| 미용 | 384 | 384 / 0 | **292** / 92 | ES는 "강아지 미용비"를 놓친다("병원비"와 같은 분절 문제) |

의미 기준 wrong은 두 엔진 모두 0건이다.

### 글자 기준에서 ES가 다른 줄 (PostgreSQL은 모든 질의에서 missed 0, wrong 0)

| 질의 | ES found / missed / wrong | 설명 |
| --- | --- | --- |
| 고양이 사료 | 0 / 0 / 67 | 띄어 쓴 글자열은 없지만 "고양이사료값"을 찾는다(의미상 맞음) |
| 동물병원 | 45 / 0 / 59 | "동물 병원 검진"을 찾는다 |
| 예방접종 | 76 / 0 / 81 | "예방 접종 했어요"를 찾는다 |
| 병원비 | 0 / 134 / 0 | 글자가 그대로 들어 있어도 못 찾는다 |
| 미용 | 292 / 92 / 0 | "강아지 미용비"를 못 찾는다 |
| 료 | 0 / 470 / 0 | 형태소 단위라서 한 글자 부분 문자열은 찾지 못한다 |

"샀다", "샀어요", "주문"은 두 엔진의 결과가 같다. "비행기", "커피"는 두 엔진 모두 0건이다.

### "병원비" 0건

nori는 "병원비"를 단독 질의로 받으면 [병, 원비]로 나눈다. 같은 단어가 메모 "병원비 결제"·"병원비 냈다" 안에 있으면 [병원, 비, …]로 나눈다. 질의는 `+memo:병 +memo:원비`(AND)가 되어, 이 메모들과 하나도 맞지 않는다.
- 같은 앱 코드로 테스트에서 재현했고, 그 동작을 테스트로 고정했다(`MemoSearchElasticsearchApiTests.noriSegmentsStandaloneWordDifferentlySoItMissesLongerMemos`).
- 측정에서는 분석기를 조정하지 않았다. 한쪽 엔진만 조정하면 비교가 공정하지 않기 때문이다.
- 완화 후보: 사용자 사전에 "병원비"와 "미용비" 등록, `nori_part_of_speech`로 조사·어미 제거, `operator=OR` + `minimum_should_match`, ngram 보조 필드.
- 측정하지 않았다: 위 후보 중 어느 것도 적용해서 재지 않았다.

## 결과 2: 검색 속도 (`http_req_duration{phase:measure}`, ms)

| 엔진 | 질의 | 지연 | p95 r1 / r2 / r3 | **p95 중앙값** | p50 중앙값 | 실패율 |
| --- | --- | --- | --- | ---: | ---: | ---: |
| PostgreSQL | common | 0 | 33.04 / 70.80 / 60.41 | **60.41** | 13.17 | 0% |
| PostgreSQL | rare | 0 | 39.47 / 72.41 / 69.57 | **69.57** | 42.65 | 0% |
| PostgreSQL | common | 2ms | 38.05 / 54.57 / 58.64 | **54.57** | 17.96 | 0% |
| PostgreSQL | rare | 2ms | 71.24 / 63.20 / 64.90 | **64.90** | 46.20 | 0% |
| ES | common | 0 | 15.91 / 14.51 / 15.14 | **15.14** | 7.51 | 0% |
| ES | rare | 0 | 14.30 / 15.02 / 10.28 | **14.30** | 7.64 | 0% |
| ES | common | 2ms | 16.22 / 14.27 / 11.75 | **14.27** | 8.76 | 0% |
| ES | rare | 2ms | 12.67 / 14.23 / 11.36 | **12.67** | 7.49 | 0% |

- **요청당 DB 문장(r1):**
  - PostgreSQL 모드는 3.00개다. 세션 확인, 목록, 합계다.
  - ES 모드는 1.00개(세션 확인)다. 목록과 합계는 ES 질의 하나(`size` + `aggs`)로 계산한다.
- **같은 시간에 처리한 요청 수(30초 측정 구간):** PostgreSQL common 0ms는 9,815~18,207건, ES는 33,437~39,020건이다.
- **2ms 조건에서 ES가 0ms보다 빠르게 나왔다.** 지연을 넣으면 ES 모드도 DB 왕복(세션 확인)이 1번 늘고 ES 호출에도 지연이 붙는다. 그런데도 p95 중앙값은 0ms보다 작게 나왔다. 장비 부하에 따른 라운드 간 편차가 지연 효과보다 크다는 뜻이다. 2ms 효과는 이 장비에서 구분되지 않는다.
- **PostgreSQL 실행 계획(`explain-postgres.txt`):**
  - 3글자 이상("고양이사료")은 trigram GIN 인덱스와 사용자 인덱스를 함께 쓴다(BitmapAnd). 목록·합계 쿼리가 각각 0.3~0.7ms다.
  - 1~2글자("료", "사료")는 trigram을 만들 수 없어 사용자 인덱스로 그 사용자의 지출을 모두 읽고 메모를 비교한다.
  - heavy 사용자(uid 100, 지출 3,600건)는 이때 합계 쿼리가 8~11ms다. normal 사용자(uid 10, 360건)는 0.7~2ms다.
  - **부하는 normal로 쟀다.** 요청당 DB 실행 시간은 약 1.4~2.6ms인데 PostgreSQL 모드 p50은 13~46ms다. 실행 계획만으로는 이 차이가 설명되지 않는다. 장비 부하에 따른 대기, DB 왕복 3번, 커넥션 대기가 섞였을 수 있지만 나눠 재지 않았다.
  - rare가 common보다 약 3배 느린 이유도 확인하지 못했다. rare 질의("샀다", "주문", "커피" 등)의 실행 계획은 보지 않았다.

### 사전 측정 (`pilot-k6/`, 1회, 지연 0, normal/heavy)

본 측정 전에 등급별로 한 번씩 돌린 값이다. 비교 조건이 본 측정과 같지 않아 참고로만 남긴다.

| 엔진 | common normal | common heavy | rare normal | rare heavy |
| --- | ---: | ---: | ---: | ---: |
| PostgreSQL p95 | 43.36 | 40.97 | 48.13 | 111.92 |
| ES p95 | 6.26 | 6.58 | 10.57 | 15.90 |

PostgreSQL은 heavy 사용자에서 rare 질의가 크게 느려진다. heavy 사용자의 짧은 질의 실행 계획(합계 8~11ms)과 맞는 방향이지만, rare 질의 전부의 계획은 보지 않았다. ES는 등급의 영향이 작다.

## 결과 3: 검색 반영 지연 (ES, `perf/search-lag.sh 50`)

지출을 만든 뒤 검색에 보일 때까지 걸린 시간이다(n=50). p50은 957ms, p95는 1,048ms, 최대는 1,053ms다.
- 작업자 폴링 주기(1초)와 ES refresh(1초) 설정이 대부분을 차지한다. 엔진 성능이 아니라 설정값이다.
- 50ms 간격으로 조회하고 조회 시간도 포함되므로, 실제 지연은 이보다 조금 작다.
- PostgreSQL 모드는 같은 트랜잭션에서 읽으므로 지연이 0이다.

## 결과 4: 쓰기 비용 (k6 `create`, 지연 0)

| 엔진 | p95 r1 / r2 / r3 | **p95 중앙값** | p50 중앙값 | 요청당 DB 문장(r1) | 실패율 |
| --- | --- | ---: | ---: | ---: | ---: |
| PostgreSQL | 12.76 / 15.99 / 14.43 | **14.43** | 8.97 | 4.00 | 0% |
| ES | 30.43 / 22.00 / 23.04 | **23.04** | 11.34 | 5.04 | 0% |

- ES 모드는 같은 트랜잭션에서 `INSERT INTO search_outbox`가 1번 더 실행된다.
  - 작업자의 문장(잠금, 대기 행 조회, 지출 재조회, `processed_at` 갱신)도 같은 DB와 장비에서 돈다.
  - 그래서 문장 수는 요청당 약 1개 늘었고, 앱 CPU와 DB를 작업자와 나눠 쓴다.
- PostgreSQL 모드의 create에도 V5의 trigram GIN 인덱스 유지 비용이 들어 있다. 그래서 2026-12-17 기준선의 create와는 직접 비교할 수 없다.
- 첫 시도는 k6가 VU마다 토큰을 고정해서 실패했다(아래 "확인하지 않은 것").

## 결과 5: ES 장애 뒤 따라잡기 (`perf/search-outage.sh 100`)

ES 컨테이너를 멈춘 채 uid 100으로 쓰기를 했다(생성 100, 수정 25, 삭제 25).
- **쓰기:** 모든 응답이 2xx였다. ES가 꺼져 있어도 쓰기는 성공한다.
- **따라잡기:** ES를 시작한 뒤 대기 행이 0이 될 때까지 21.6초가 걸렸다. 그중 ES가 응답하기까지가 20.2초다.
- **정합성:** 메모 있는 지출의 (id, memo)를 비교했다. DB 3,122건, ES 3,122건, 차이 0건이다.
- **정리:** 스크립트가 만든 지출은 API로 지웠다.

## 해석

- **속도:** ES는 p95를 PostgreSQL의 약 1/4~1/5로 낮췄다. 같은 시간의 처리량은 common 약 3배, rare 약 4배다(0ms 중앙값 기준).
  - ES 모드는 DB 문장이 1개로 줄고, 목록과 합계를 ES 질의 하나로 계산한다.
  - PostgreSQL이 느린 원인은 확정하지 못했다. heavy 사용자의 1~2글자 질의는 사용자 범위 스캔으로 합계가 8~11ms라 확실히 느리다. 하지만 부하를 잰 normal 사용자는 DB 실행이 3ms 안쪽이라, 측정된 13~46ms의 대부분은 실행 계획 밖(장비 부하, 왕복 3번, 대기)에 있다.
  - 사용자당 지출이 수천 건 이상이면, 짧은 질의를 막거나 합계를 따로 내지 않는 쪽이 ES 도입보다 싸게 고칠 수 있다(측정하지 않았다).
- **품질:** 의미 기준 재현율은 질의마다 이기고 지는 쪽이 갈린다.
  - ES가 나은 경우: 띄어쓰기가 다를 때("고양이 사료", "동물 병원", "예방 접종").
  - ES가 나쁜 경우: 독립된 합성어("병원비", "미용비")와 한 글자 부분 문자열("료").
  - 두 엔진 모두 못 하는 것: 조사가 붙은 질의("사료를"), 합성어 질의가 짧은 메모를 찾는 경우("고양이사료" → "사료 한 포대"), 동의어("병원" ↔ "진료").
  - ES는 조정(사용자 사전, 품사 필터, OR + `minimum_should_match`)으로 개선할 여지가 있다. 이 측정은 조정하지 않은 상태의 비교다.
- **대가:** 쓰기마다 아웃박스 기록과 작업자 부하가 붙는다(create p95 +8.6ms). 약 1초의 반영 지연이 생긴다. 탈퇴·재색인·장애 복구처럼 지켜야 할 운영 절차가 늘어난다(R7~R9).
  - ES가 멈춰도 쓰기는 성공하고, 다시 켜면 차이 없이 따라잡았다.

## 재현 방법

`perf/README.md`의 "메모 검색 비교" 절과 같은 순서로 실행한다. `PETGYEBU_JWT_SECRET`이 셸에 있어야 하고, 8090 포트가 비어 있어야 한다.

```sh
perf/latency.sh up
perf/search-app.sh postgres                       # 터미널 B. 뜬 뒤 아래 시드
docker exec -i petgyebu-perf-pg psql -U perf -d perf -v users=200 -v months=12 -f - < perf/seed.sql
docker exec -i petgyebu-perf-pg psql -U perf -d perf -f - < perf/seed-memos.sql
R=perf/results/<날짜>-memo-search
perf/search-quality.sh 100 $R/quality-postgres.md postgres
perf/search-quality.sh 10 $R/quality-postgres-uid10.md postgres
perf/search-load.sh $R postgres search            # 약 11분
perf/search-load.sh $R postgres create
# 터미널 B: Ctrl+C 후 perf/search-app.sh elasticsearch (시작 때 재색인)
perf/search-quality.sh 100 $R/quality-elasticsearch.md elasticsearch
perf/search-quality.sh 10 $R/quality-elasticsearch-uid10.md elasticsearch
perf/search-load.sh $R elasticsearch search
perf/search-load.sh $R elasticsearch create
perf/search-lag.sh 50 > $R/lag-elasticsearch.txt
perf/search-outage.sh 100 > $R/outage-elasticsearch.txt   # ES를 껐다 켜므로 마지막에
perf/latency.sh down
grep -rl eyJ $R                                   # 토큰이 남지 않았는지(0건이어야 한다)
```

이번 측정은 ES 모드를 먼저, PostgreSQL 모드를 나중에 쟀다. `EXPLAIN` 쿼리는 `explain-postgres.txt` 맨 앞에 있다.

## 확인하지 않은 것

- **k6 토큰 배정:** `baseline.js`는 원래 VU마다 토큰 하나를 고정한다. 그래서 `create`를 오래 돌리면 약 20명이 몇 초 만에 월 상한(1,000건)에 닿고, 그 뒤로는 409 거절 경로를 잰다.
  - ES create의 첫 시도에서 57~71%가 실패해 알아냈다. `TOKEN_PICK=random`으로 다시 쟀다.
  - 2026-12-17 기준선의 create와 mixed가 이 영향을 받았는지는 확인하지 않았다.
- **분석기 조정 효과:** 사용자 사전, 품사 필터, OR 질의, ngram 보조 필드는 적용해서 재지 않았다.
- **더 큰 규모:** 사용자당 지출 수만 건, 전체 수백만 건은 재지 않았다. ES 힙 512MB와 단일 샤드에서만 쟀다.
- **장비 분리:** 앱, k6, PostgreSQL, ES가 같은 장비에서 돌아 load average가 11~18이었다. 라운드 간 편차가 크고(PostgreSQL common p95 33~71ms), 2ms 지연 효과는 구분되지 않는다.
- **엔진 순서·부하 교란:** ES를 먼저, PostgreSQL을 나중에 쟀고 라운드마다 load가 달랐다. 순서를 바꾸거나 섞어서 다시 재지 않았다.
- **PostgreSQL 지연의 원인 분해:** normal 사용자 부하에서 DB 실행 시간(약 1.4~2.6ms)과 응답 시간(p50 13~46ms)의 차이를 나누어 재지 않았다. rare 질의의 실행 계획도 보지 않았다.
- **create 정리 뒤 상태:** 실행마다 만든 지출을 지웠으므로 r2·r3는 dead tuple과 GIN 인덱스가 부푼 상태에서 시작했다. VACUUM은 하지 않았다.
- **동시성 시나리오:** 앱 여러 대, 재색인과 쓰기의 실제 동시 실행, 탈퇴 중 작업자 경합은 테스트(잠금을 흉내 내거나 `created_at`을 조작)로만 확인했다. 부하에서는 재지 않았다.
- **오래 걸리는 작업자:** 쓰기가 계속 들어오면 `tick()`이 스케줄러 스레드를 오래 잡는다(R12). 반복 횟수 상한은 없다.
- **독이 되는 아웃박스 행:** 계속 실패하는 행 하나가 배치 전체를 막는다(코드에 `shortcut:` 주석). 재시도·격리는 없다.
- **재색인 운영:** 재색인 전에 이전 별칭 인덱스를 잠금 밖에서 읽는다. 정리에 실패한 `expenses_vN+1`이 남으면 다음 재색인이 실패한다. `reindex-on-start`는 ES가 내려가 있으면 부팅을 실패시킨다. 이 runner 자체의 테스트는 없다.
- **API 세부:** 검색 합계와 목록은 한 스냅숏이 아니라 두 번 읽는다(PostgreSQL 모드). `limit=abc`의 응답 코드, 기본 `limit` 20, 검증 순서는 테스트로 고정하지 않았다.
- **로그:** ES 클라이언트의 `tracer` 로거를 TRACE로 켜면 요청 본문(검색어)이 남는다. 측정 중에는 켜지 않았다.
