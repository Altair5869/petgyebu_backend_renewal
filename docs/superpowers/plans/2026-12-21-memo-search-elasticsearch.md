# 지출 메모 검색 Elasticsearch 실험 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 메모 검색 API를 PostgreSQL 기준선과 Elasticsearch(nori) 두 엔진으로 만들고, 아웃박스로 ES를 동기화한 뒤 품질·속도·반영 지연·쓰기 비용·장애 복구를 측정한다.

**Architecture:** 새 `search` 패키지에 검색어·커서·엔진 두 개·서비스·컨트롤러를 둔다. 엔진은 `petgyebu.search.engine`으로 고른다. ES 모드에서는 `ExpenseService`의 쓰기와 같은 트랜잭션에 `search_outbox` 행을 남긴다. 앱 안의 작업자가 그 행으로 DB의 현재 지출을 읽어 ES 별칭 `expenses`에 bulk 반영한다. 재색인은 새 버전 인덱스를 채운 뒤 별칭을 옮기고, 재색인 중 생긴 아웃박스를 다시 반영한다.

**Tech Stack:** Java 25, Spring Boot 4.1.1, Spring Data JDBC, PostgreSQL 16 + `pg_trgm`, Flyway, `spring-boot-starter-elasticsearch`(Elasticsearch Java client 9.4.5), Elasticsearch 9.4.5 + `analysis-nori`, Testcontainers, k6

**Spec:** `docs/superpowers/specs/2026-12-21-memo-search-elasticsearch-design.md`

## Global Constraints

- 브랜치 `experiment/memo-search-es`(Redis 실험 브랜치 위). develop에 병합하지 않는다. `docs/00`·`docs/09` 계약 문서는 바꾸지 않는다.
- 기본값은 `petgyebu.search.engine=postgres`다. 이때는 ES에 연결하지 않고, 아웃박스 행을 만들지 않으며, ES 없이 앱이 뜬다.
- ES 이미지는 `docker.elastic.co/elasticsearch/elasticsearch:9.4.5`에 `analysis-nori`를 설치한 것이다. 단일 노드로 돌리고, 보안 기능을 끄고, 힙은 `-Xms512m -Xmx512m`이다.
- 검색어 `q`는 앞뒤 공백을 제거한 뒤 1~50 코드 포인트여야 한다. NUL이 있으면 400 `INVALID_REQUEST`(`q`)다. `limit`은 1~50, 기본 20이다.
- 정렬은 `(expense_date, id)` 역순이다. 응답은 `{items, nextCursor, totalCount, totalAmount}`이고 합계는 결과 전체 기준이다.
- ES 모드에서 ES 장애가 나면 검색은 503 `SEARCH_UNAVAILABLE`이다. 지출 쓰기는 ES 상태와 무관하게 성공한다.
- ES 질의는 항상 `bool.filter`에 `term: {user_id}`를 넣는다. 사용자 입력은 `match`에만 쓰고 `query_string` 등 문법을 해석하는 질의에는 넣지 않는다.
- 검색어와 메모는 로그에 남기지 않는다. 작업자 실패 로그에는 지출 ID와 예외 종류만 남긴다.
- FK·UNIQUE는 유지하고 DB CHECK·ON DELETE CASCADE는 두지 않는다. `search_outbox.expense_id`에는 FK를 걸지 않는다.
- 완료 전에 `./gradlew test --no-daemon`이 통과해야 한다. ES 통합 테스트는 Testcontainers로 돌린다.
- 측정은 Redis 캐시를 끈 상태(`PETGYEBU_STATS_CACHE_ENABLED` 미설정)로만 한다.

## Review Focus

1. 다른 사용자가 발급받은 커서나 다른 검색어의 커서를 쓰면 400 `INVALID_CURSOR`여야 한다. 결과가 섞이면 안 된다. → Task 2·3 테스트
2. `%`, `_`, `\`, `"`, `*`, `(`처럼 SQL·ES에서 특별한 문자가 든 검색어는 그 글자를 그대로 찾아야 하고 500이 나면 안 된다. → Task 3·4 테스트
3. 조사·기호만 있는 검색어(예: `"을"`, `"!!!"`)로 nori 토큰이 0개 나오면 200과 빈 결과여야 한다. → Task 4 테스트
4. 일괄 삭제 요청에 다른 사용자의 지출 ID가 섞여 있으면 그 ID는 아웃박스에 남지 않아야 한다. 남으면 작업자가 남의 문서를 다시 쓰게 된다. → Task 5 테스트
5. 메모를 `null`로 지우거나 공백으로 바꾸면 ES 문서도 지워져야 한다. 옛 메모로 계속 검색되면 안 된다. → Task 6 테스트

---

## 파일 구조

| 파일 | 책임 |
|---|---|
| `build.gradle` | ES 스타터·Testcontainers ES 의존성 |
| `docker/elasticsearch/Dockerfile` | nori 설치 ES 이미지. 테스트와 perf가 함께 쓴다 |
| `src/main/resources/db/migration/V5__memo_search_experiment.sql` | `pg_trgm`, memo trigram 인덱스, `search_outbox` |
| `src/main/resources/search/expenses-index.json` | ES 인덱스 설정·매핑 |
| `search/MemoSearchQuery.java` | 검색어 검증·정규화 |
| `search/SearchCursor.java` | 사용자·검색어에 묶인 커서 |
| `search/MemoSearchEngine.java` | 엔진 인터페이스와 결과 타입 |
| `search/PostgresMemoSearch.java` | `ILIKE` 엔진 |
| `search/ExpenseIndex.java` | ES 인덱스 접근(생성, bulk, 사용자 삭제, 검색) |
| `search/ElasticsearchMemoSearch.java` | ES 엔진 |
| `search/MemoSearchService.java`, `search/MemoSearchController.java` | API |
| `search/SearchSync.java` | 아웃박스 기록, 탈퇴 시 ES 삭제(ES 모드에서만 동작) |
| `search/OutboxWorker.java` | 아웃박스 반영·정리 주기 작업 |
| `search/Reindexer.java` | 전체 재색인과 기동 시 실행 |
| `common/ApiException.java` | `searchUnavailable()` 추가 |
| `expense/ExpenseService.java`, `expense/ExpenseRepository.java`, `user/UserService.java` | 아웃박스 연결 |
| `src/test/.../support/NoriElasticsearch.java` | 테스트용 ES 컨테이너 |
| `perf/…` | 시드 메모, 질의 세트, 측정 스크립트, 결과 문서 |

(경로의 `search/`, `expense/` 등은 `src/main/java/org/altair/petgyebu_backend_renewal/` 아래다. 테스트도 같은 패키지 구조를 쓴다.)

---

### Task 1: 의존성, 마이그레이션, ES 테스트 기반

**Files:**
- Modify: `build.gradle`
- Create: `src/main/resources/db/migration/V5__memo_search_experiment.sql`
- Create: `docker/elasticsearch/Dockerfile`
- Create: `src/main/resources/search/expenses-index.json`
- Create: `src/test/java/org/altair/petgyebu_backend_renewal/support/NoriElasticsearch.java`
- Modify: `src/test/java/org/altair/petgyebu_backend_renewal/FlywayBaselineSchemaTests.java:43-44`
- Modify: `src/main/resources/application.yaml`

**Interfaces:**
- Produces: `NoriElasticsearch.container()`. 새 `ElasticsearchContainer`를 돌려주고, 테스트 클래스가 `@Container @ServiceConnection static`으로 쓴다.
- Produces: 테이블 `search_outbox(id bigserial PK, expense_id bigint NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), processed_at timestamptz)`, 인덱스 `ix_search_outbox_pending ON search_outbox (id) WHERE processed_at IS NULL`, `ix_expenses_memo_trgm ON expenses USING gin (memo gin_trgm_ops)`, `CREATE EXTENSION IF NOT EXISTS pg_trgm`
- Produces: 설정 `petgyebu.search.engine: ${PETGYEBU_SEARCH_ENGINE:postgres}`, `petgyebu.search.outbox.poll-interval: ${PETGYEBU_SEARCH_POLL_INTERVAL:1s}`, `petgyebu.search.reindex-on-start: ${PETGYEBU_SEARCH_REINDEX_ON_START:false}`, `spring.elasticsearch.connection-timeout: 500ms`, `spring.elasticsearch.socket-timeout: 2s`

- [ ] **Step 1: 스키마 테스트를 먼저 고친다.** `createsOnlyTheDesignedTables`의 기대 목록에 `"search_outbox"`를 더한다. 새 테스트 `memoSearchExperimentObjectsExist`를 추가한다. 이 테스트는 `pg_extension`에 `pg_trgm`이 있는지, `pg_indexes`에 `ix_expenses_memo_trgm`과 `ix_search_outbox_pending`이 있는지 확인한다.
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --no-daemon --tests '*FlywayBaselineSchemaTests'` → FAIL(`search_outbox` 없음)
- [ ] **Step 3: V5 마이그레이션을 작성한다.** 위 Interfaces의 객체만 만든다.
- [ ] **Step 4: 의존성을 추가한다.** `implementation 'org.springframework.boot:spring-boot-starter-elasticsearch'`, `testImplementation 'org.springframework.boot:spring-boot-starter-elasticsearch-test'`, `testImplementation 'org.testcontainers:testcontainers-elasticsearch'`
- [ ] **Step 5: 이미지와 인덱스 정의를 만든다.**
  - Dockerfile: `FROM docker.elastic.co/elasticsearch/elasticsearch:9.4.5`, `RUN bin/elasticsearch-plugin install --batch analysis-nori`
  - `expenses-index.json`:
    - settings: `number_of_shards: 1`, `number_of_replicas: 0`
    - 분석기: tokenizer `nori_mixed`(`type: nori_tokenizer`, `decompound_mode: mixed`), analyzer `memo_nori`(`nori_mixed` + `lowercase`)
    - mappings: `dynamic: strict`. 필드는 `id` long, `user_id` long, `expense_date` date, `amount` long, `category` keyword, `memo` text(`analyzer: memo_nori`)
  - `NoriElasticsearch.container()`:
    - 이미지: `new ImageFromDockerfile("petgyebu-es-nori:9.4.5", false).withDockerfile(Path.of("docker/elasticsearch/Dockerfile"))`를 `asCompatibleSubstituteFor("docker.elastic.co/elasticsearch/elasticsearch")`로 쓴다.
    - 환경: `xpack.security.enabled=false`, `discovery.type=single-node`, `ES_JAVA_OPTS=-Xms512m -Xmx512m`
- [ ] **Step 6: 설정을 추가하고 테스트를 통과시킨다.** `application.yaml`에 Interfaces의 설정을 넣는다. `./gradlew test --no-daemon --tests '*FlywayBaselineSchemaTests' --tests '*PetgyebuBackendRenewalApplicationTests'` → PASS. 기본 postgres 모드에서 ES 없이 컨텍스트가 뜨는지도 이것으로 확인한다.
- [ ] **Step 7: 커밋한다.** `git commit -m "chore: add the memo search experiment schema and Elasticsearch test image"`

### Task 2: 검색어와 커서

**Files:**
- Create: `search/MemoSearchQuery.java`, `search/SearchCursor.java`
- Test: `search/MemoSearchQueryTests.java`, `search/SearchCursorTests.java`

**Interfaces:**
- Produces: `record MemoSearchQuery(String text)`, `static MemoSearchQuery parse(String raw)`
  - strip 후 검증한다. null·빈 값·50 코드 포인트 초과·NUL이면 `ApiException.invalidRequest("q", …)`를 던진다.
  - `String likePattern()`: `\`, `%`, `_`를 `\`로 이스케이프하고 앞뒤에 `%`를 붙인다.
- Produces: `record SearchCursor(long userId, String queryHash, LocalDate expenseDate, long id)`, `String encode()`, `static SearchCursor decode(String token, long userId, MemoSearchQuery query)`
  - `static String hash(MemoSearchQuery q)`: 정규화한 검색어 SHA-256의 앞 16 hex다. `queryHash`에 쓰며, 검색어 원문은 커서에 넣지 않는다.
  - 형식 오류, 다른 사용자, 다른 해시는 `ApiException.invalidCursor()`다.
  - 인코딩은 기존 `ExpenseService.Cursor`처럼 `:`로 이은 뒤 Base64 URL(패딩 없음)로 만든다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
```java
@Test void stripsAndAcceptsFiftyCodePoints() { assertThat(MemoSearchQuery.parse("  사료 ").text()).isEqualTo("사료"); assertThat(MemoSearchQuery.parse("가".repeat(50)).text()).hasSize(50); }
@Test void rejectsBlankTooLongAndNul() { /* null, "", "   ", "가".repeat(51), "😀".repeat(51), "a\u0000b" → ApiException, 400, field "q" */ }
@Test void countsCodePointsNotChars() { assertThat(MemoSearchQuery.parse("😀".repeat(50)).text()).isNotNull(); }
@Test void escapesLikeWildcards() { assertThat(MemoSearchQuery.parse("50%_off\\").likePattern()).isEqualTo("%50\\%\\_off\\\\%"); }
@Test void cursorRoundTripsAndHidesQuery() { var q = MemoSearchQuery.parse("사료"); String t = new SearchCursor(1, SearchCursor.hash(q), LocalDate.of(2026,10,2), 7).encode(); assertThat(new String(Base64.getUrlDecoder().decode(t), UTF_8)).doesNotContain("사료"); assertThat(SearchCursor.decode(t, 1, q).id()).isEqualTo(7); }
@Test void cursorRejectsOtherUserOtherQueryAndGarbage() { /* decode(t, 2, q), decode(t, 1, parse("간식")), decode("!!", 1, q) → INVALID_CURSOR */ }
```
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --no-daemon --tests '*MemoSearchQueryTests' --tests '*SearchCursorTests'` → 컴파일 FAIL
- [ ] **Step 3: 두 레코드를 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS
- [ ] **Step 5: 커밋한다.** `git commit -m "feat: add memo search query and cursor (experiment)"`

### Task 3: PostgreSQL 엔진과 검색 API

**Files:**
- Create: `search/MemoSearchEngine.java`, `search/PostgresMemoSearch.java`, `search/MemoSearchService.java`, `search/MemoSearchController.java`
- Modify: `expense/ExpenseRepository.java`(쿼리 3개 추가), `expense/ExpenseController.java`(`ExpenseResponse`를 `public`으로)
- Test: `search/MemoSearchPostgresApiTests.java`

**Interfaces:**
- Consumes: `MemoSearchQuery`, `SearchCursor` (Task 2)
- Produces:
  - `interface MemoSearchEngine { Result search(long userId, MemoSearchQuery query, SearchCursor after, int limit); record Result(List<Expense> items, long totalCount, long totalAmount) {} }`
    - `after`는 첫 페이지면 null이다. `items`는 최대 `limit`개다.
    - 서비스가 다음 페이지 유무를 알 수 있도록 `limit + 1`로 부른다.
  - `PostgresMemoSearch`: `@ConditionalOnProperty(name="petgyebu.search.engine", havingValue="postgres", matchIfMissing=true)`
  - `ExpenseRepository` 쿼리
    - `findMemoMatches(long userId, String pattern, int limit)`
    - `findMemoMatchesAfter(long userId, String pattern, LocalDate cursorDate, long cursorId, int limit)`
    - `MemoTotals memoMatchTotals(long userId, String pattern)`, `record MemoTotals(long count, long amount)`
    - 조건은 `user_id = :userId AND memo ILIKE :pattern ESCAPE '\'`이다. 정렬·커서는 기존 `findFirstPage`/`findPageAfter`와 같은 모양이다.
  - `MemoSearchService.search(long userId, String q, int limit, String cursor) → Page`, `record Page(List<Expense> items, String nextCursor, long totalCount, long totalAmount)`
    - 검증 순서: `q` 파싱 → `limit`(1~50, 아니면 `invalidRequest("limit", …)`) → 커서 해석
  - `GET /api/v1/expenses/search`
    - 응답 `record MemoSearchResponse(List<ExpenseController.ExpenseResponse> items, String nextCursor, long totalCount, long totalAmount)`

- [ ] **Step 1: 실패하는 API 테스트를 쓴다.** PostgreSQL Testcontainers와 기본 설정으로 돈다. 인증은 기존 API 테스트처럼 `TestAuthConfig`의 가짜 로그인을 쓴다.
```java
@Test void findsOwnMemosNewestFirstWithTotals()          // A: "고양이사료값"(10/02, 30000), "사료"(10/05, 20000), "간식"(10/03); B: "사료"(10/04) → items 2개, 날짜 순서 10/05, 10/02, totalCount 2, totalAmount 50000
@Test void neverReturnsOtherUsersExpenses()              // B의 지출이 items·합계에 없다
@Test void pagesWithoutGapsOrDuplicates()                // 25건 일치, limit=10 → 10/10/5, 모든 페이지 totalCount 25, 마지막 nextCursor null, id 집합 = 25건
@Test void rejectsCursorFromOtherUserOrOtherQuery()     // A의 커서를 B가 쓰거나, A가 q="간식"으로 쓰면 400 INVALID_CURSOR
@Test void validatesQAndLimit()                          // q 없음, q="   ", q 51자, limit=0, limit=51 → 400 INVALID_REQUEST, fields[0].field 각각 q/limit
@Test void treatsLikeWildcardsLiterally()                // 메모 "50% 할인", "5000원" 중 q="50%" → 1건, q="_" → 0건
@Test void searchPathDoesNotCollideWithExpenseById()    // GET /api/v1/expenses/search 가 404·400(경로 변수 변환 실패)이 아니다
@Test void requiresAuthentication()                      // 토큰 없이 401
```
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --no-daemon --tests '*MemoSearchPostgresApiTests'` → FAIL(404)
- [ ] **Step 3: 엔진·서비스·컨트롤러·저장소 쿼리를 구현한다.** 서비스는 `limit + 1`개를 받는다. 다음 페이지가 있으면 `limit`개로 자르고, 마지막 항목으로 `nextCursor`를 만든다.
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS. 이어서 `./gradlew test --no-daemon` 전체 → PASS
- [ ] **Step 5: 커밋한다.** `git commit -m "feat: add memo search API with a PostgreSQL baseline (experiment)"`

### Task 4: ES 인덱스와 ES 엔진

**Files:**
- Create: `search/ExpenseIndex.java`, `search/ElasticsearchMemoSearch.java`
- Modify: `common/ApiException.java`(`searchUnavailable()`: 503, `SEARCH_UNAVAILABLE`, 메시지 `"검색을 잠시 사용할 수 없습니다."`)
- Test: `search/MemoSearchElasticsearchApiTests.java`, `search/MemoSearchElasticsearchDownApiTests.java`

**Interfaces:**
- Consumes: `MemoSearchEngine`, `MemoSearchQuery`, `SearchCursor` (Task 2·3), `ElasticsearchClient`(Boot 자동 구성)
- Produces: `ExpenseIndex`(ES 모드에서만 빈 생성, `@ConditionalOnProperty(havingValue="elasticsearch")`)
  - `static final String ALIAS = "expenses"`
  - `void ensureIndex()`: 별칭이 없으면 `expenses_v1`을 `expenses-index.json`으로 만들고 별칭을 붙인다. 이미 있으면 아무것도 하지 않는다.
  - `void apply(List<Expense> upserts, Collection<Long> deletes)`: bulk 요청 하나로 반영한다.
    - 메모가 null이거나 공백인 지출은 upsert가 아니라 delete로 보낸다.
    - delete의 `not_found`는 성공으로 본다. 그 밖에 실패한 항목이 하나라도 있으면 `IllegalStateException`을 던진다.
    - `refresh`는 기본값을 둔다(테스트에서만 `refreshForTest()`).
  - `void deleteUser(long userId)`: `delete_by_query`(`term user_id`)
  - `MemoSearchEngine.Result search(long userId, MemoSearchQuery q, SearchCursor after, int limit)`
    - 질의: `bool.filter: term user_id`, `bool.must: match memo {query, operator: and}`
    - 정렬: `expense_date desc, id desc`. 다음 페이지는 `search_after`
    - 합계: `track_total_hits: true`와 `sum(amount)` 집계
  - `String createVersionedIndex(int version)`, `void bulkIndex(String index, List<Expense> rows)`, `void moveAlias(String toIndex)`, `List<String> indicesBehindAlias()`, `void deleteIndex(String index)`: Task 7이 쓴다.
  - `void refreshForTest()`
- Produces: `ElasticsearchMemoSearch`(`havingValue="elasticsearch"`). `ExpenseIndex.search`에 위임한다. `ElasticsearchException`, `IOException`, 전송 계층 예외는 `ApiException.searchUnavailable()`로 바꾼다. 예외 메시지에 검색어를 넣지 않는다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
  - `MemoSearchElasticsearchApiTests` 설정: `@SpringBootTest(properties = "petgyebu.search.engine=elasticsearch")`, PostgreSQL과 `NoriElasticsearch` 컨테이너
  - 테스트 데이터: DB에 지출을 넣고 `expenseIndex.apply(rows, List.of())`와 `refreshForTest()`로 색인한다. 아웃박스 작업자에 의존하지 않는다.
```java
@Test void noriFindsWordInsideCompoundAndInflection() // A: "고양이사료값", "사료를 샀다", "간식" → q="사료" 2건
@Test void andOperatorRequiresAllTerms()              // "고양이 사료", "강아지 사료" → q="고양이 사료" 1건
@Test void neverReturnsOtherUsersExpenses()           // B의 "사료"는 items·합계에 없다
@Test void pagesAndTotalsLikePostgres()              // 25건, limit=10 → 10/10/5, totalCount 25, totalAmount 합, 마지막 nextCursor null
@Test void specialCharactersAreNotQuerySyntax()       // q="사료 OR 간식", q="*", q="\"(" → 200(500 아님). "사료 OR 간식"은 OR로 해석되지 않는다(간식만 있는 메모는 나오지 않는다)
@Test void queryWithNoTokensReturnsEmpty()            // q="을", q="!!!" → 200, items [], totalCount 0, totalAmount 0
@Test void blankMemoIsDeletedNotIndexed()            // apply([memo "   " 지출]) 뒤 그 ID 문서가 없다
```
  - `MemoSearchElasticsearchDownApiTests`: `spring.elasticsearch.uris=http://127.0.0.1:1`
```java
@Test void searchIs503WhenElasticsearchIsDown()      // 503, code SEARCH_UNAVAILABLE
@Test void expenseWritesStillSucceed()               // POST /expenses 201, PATCH 200, DELETE 204
@Test void failureLogDoesNotContainQuery(CapturedOutput out) // @ExtendWith(OutputCaptureExtension.class), q="비밀메모검색어" 503 뒤 out에 그 문자열이 없다
```
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --no-daemon --tests '*MemoSearchElasticsearch*'` → FAIL
- [ ] **Step 3: `ExpenseIndex`, `ElasticsearchMemoSearch`, `searchUnavailable()`을 구현한다.** `search()` 안에서 `ensureIndex()`를 부르지 않는다. 별칭이 없으면 그대로 503이다. 인덱스를 만드는 일은 작업자(Task 6)와 재색인(Task 7)이 맡는다. 테스트는 `@BeforeEach`에서 `ensureIndex()`를 부른다.
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS. `expenseWritesStillSucceed`는 Task 5 전에도 통과해야 한다(쓰기 경로가 아직 ES를 부르지 않는다).
- [ ] **Step 5: 커밋한다.** `git commit -m "feat: add the Elasticsearch memo search engine (experiment)"`

### Task 5: 아웃박스 기록

**Files:**
- Create: `search/SearchSync.java`
- Modify: `expense/ExpenseService.java`(create, createAll, update, delete, deleteAll), `expense/ExpenseRepository.java:46-48`, `user/UserService.java:72-80`
- Test: `search/SearchOutboxRecordingTests.java`

**Interfaces:**
- Produces: `SearchSync`(항상 빈이다. 생성자에서 `petgyebu.search.engine`을 읽어 `enabled`를 정한다. `StatsCache`와 같은 패턴)
  - `void recordChanged(Collection<Long> expenseIds)`
    - 꺼져 있거나 빈 목록이면 아무것도 하지 않는다.
    - `JdbcTemplate.batchUpdate("INSERT INTO search_outbox (expense_id) VALUES (?)")`로 넣는다.
    - **반드시 호출자의 트랜잭션 안에서 부른다.**
  - `void userWithdrawn(long userId)`
    - 꺼져 있으면 아무것도 하지 않는다.
    - 켜져 있으면 `ObjectProvider<ExpenseIndex>`로 `deleteUser`를 부른다. 실패하면 warn 로그(예외 종류만)를 남기고 삼킨다.
- Produces: `ExpenseRepository.deleteAllByIds`를 `@Query("DELETE FROM expenses WHERE user_id = :userId AND id IN (:ids) RETURNING id") List<Long> deleteAllByIds(long userId, Collection<Long> ids)`로 바꾼다(`@Modifying` 제거). `ExpenseService.deleteAll`은 그 목록의 크기를 돌려준다.
- 각 쓰기 경로의 변경(기존 `statsCache.evict` 위치는 그대로 두고 커밋 뒤에 남긴다)
  - **create:** `expenses.save(...)`와 `searchSync.recordChanged(List.of(saved.id()))`를 `tx.execute`로 감싼다. 기존 `DataIntegrityViolationException` 처리는 그대로 바깥에 둔다.
  - **createAll:** 기존 `tx.execute` 안에서 저장한 ID들을 기록한다.
  - **update:** `expenses.update(...)`와 기록을 `tx.execute`로 감싼다. 없으면 롤백되고 404다.
  - **delete:** `expenses.delete(...)`가 1이면 같은 트랜잭션에서 기록한다. 0이면 404다.
  - **deleteAll:** `deleteAllByIds`가 돌려준 ID만 같은 트랜잭션에서 기록한다.
  - **withdraw:** 트랜잭션 커밋 뒤 `searchSync.userWithdrawn(userId)`를 부른다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
  - 설정: `@SpringBootTest(properties = {"petgyebu.search.engine=elasticsearch", "spring.elasticsearch.uris=http://127.0.0.1:1", "petgyebu.search.outbox.poll-interval=1h"})`. PostgreSQL만 띄우고, ES 연결은 일부러 실패하게 둔다.
  - `outboxIds()`는 `SELECT expense_id FROM search_outbox ORDER BY id`다.
```java
@Test void createRecordsOne()                        // POST 201 → outboxIds == [새 id]
@Test void idempotentReplayRecordsNothingMore()      // 같은 Idempotency-Key 재요청 200 → 여전히 1행
@Test void batchCreateRecordsEach()                  // 3건 → 3행, id 일치
@Test void updateRecordsAndMissingUpdateRecordsNothing() // PATCH 200 → +1행, 없는 id PATCH 404 → 그대로
@Test void deleteRecordsAndMissingDeleteRecordsNothing()
@Test void batchDeleteRecordsOnlyActuallyDeletedOwnIds() // A가 [A1, A2, B1, 999] 삭제 요청 → 응답 deletedCount 2, outbox에 A1·A2만 (B1 없음)
@Test void monthlyLimitRejectionRecordsNothing()     // 상한 도달 상태의 POST 409 → 행 증가 없음
@Test void postgresModeRecordsNothing()               // 별도 중첩 클래스나 테스트 클래스, engine=postgres: POST → 0행
```
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --no-daemon --tests '*SearchOutboxRecordingTests'` → FAIL
- [ ] **Step 3: `SearchSync`를 만들고, 저장소와 서비스 쓰기 경로를 위 목록대로 바꾼다.**
- [ ] **Step 4: 통과를 확인한다.** 같은 명령, 그리고 `--tests '*Expense*' --tests '*StatsCache*'`(기존 지출·캐시 테스트 회귀) → PASS
- [ ] **Step 5: 커밋한다.** `git commit -m "feat: record memo search outbox rows with expense writes (experiment)"`

### Task 6: 아웃박스 작업자와 탈퇴 반영

**Files:**
- Create: `search/OutboxWorker.java`
- Test: `search/OutboxWorkerTests.java`, `search/OutboxWorkerElasticsearchDownTests.java`

**Interfaces:**
- Consumes: `ExpenseIndex.ensureIndex/apply/deleteUser` (Task 4), `SearchSync` (Task 5), `ExpenseRepository.findAllById`
- Produces: `OutboxWorker`(`@ConditionalOnProperty(havingValue="elasticsearch")`, `@EnableScheduling`은 이 클래스나 그 전용 설정에만 둔다)
  - `@Scheduled(fixedDelayString = "${petgyebu.search.outbox.poll-interval}") void tick()`: `drainOnce()`를 부르고 예외는 warn 로그로 삼킨다.
  - `int drainOnce()`
    - 한 `TransactionTemplate` 안에서 다음을 한다.
      1. `SELECT id, expense_id FROM search_outbox WHERE processed_at IS NULL ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED`
      2. 고른 `expense_id`들의 현재 행을 `findAllById`로 읽는다. 있는 것은 upsert, 없는 것은 delete로 나눈다.
      3. `ensureIndex()`, `apply(upserts, deletes)`
      4. `UPDATE search_outbox SET processed_at = now() WHERE id IN (...)`
    - 처리한 행 수를 돌려준다. `apply`가 던지면 트랜잭션은 롤백되고 예외를 그대로 던진다.
  - `@Scheduled(fixedDelay = 1, timeUnit = HOURS) int purgeProcessed()`: `DELETE FROM search_outbox WHERE processed_at < now() - interval '1 day'`
- 실패 로그 형식: `"search outbox apply failed: {} rows, {}"`(행 수, 예외 클래스 이름). 메모·검색어는 넣지 않는다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
  - `OutboxWorkerTests` 설정: ES 모드, PostgreSQL과 `NoriElasticsearch` 컨테이너, `poll-interval=1h`(자동 실행 방지)
  - 각 테스트는 API로 쓰고, `worker.drainOnce()`, `expenseIndex.refreshForTest()` 뒤 `GET /expenses/search`로 확인한다.
```java
@Test void createdMemoBecomesSearchable()
@Test void editedMemoReplacesOldText()              // "사료" → "간식": q=사료 0건, q=간식 1건
@Test void clearedMemoRemovesDocument()              // PATCH memo null → q=사료 0건 (Review Focus 5)
@Test void whitespaceMemoRemovesDocument()           // PATCH memo "   " → 0건
@Test void deletedAndBatchDeletedExpensesDisappear()
@Test void processedRowsAreMarkedAndNotReapplied()   // drainOnce()==N, 다시 drainOnce()==0, processed_at NOT NULL
@Test void purgeDeletesOnlyRowsProcessedOverADayAgo() // processed_at을 now()-25h / now()-1h로 직접 넣고 purge → 앞의 것만 삭제
@Test void withdrawalDeletesUsersDocuments()        // A·B 색인 → A 탈퇴 → refresh → ES에 user_id A 문서 0, B는 남음
```
  - `OutboxWorkerElasticsearchDownTests`: ES uris `http://127.0.0.1:1`
```java
@Test void failedApplyLeavesRowsPending()           // POST 후 drainOnce()가 예외를 던지고, search_outbox processed_at IS NULL 1행 그대로
@Test void failureLogDoesNotContainMemo(CapturedOutput out) // 메모 "비밀메모내용"으로 POST, tick() 뒤 out에 그 문자열이 없다
```
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --no-daemon --tests '*OutboxWorker*'` → FAIL
- [ ] **Step 3: `OutboxWorker`를 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS
- [ ] **Step 5: 커밋한다.** `git commit -m "feat: apply the memo search outbox to Elasticsearch (experiment)"`

### Task 7: 전체 재색인

**Files:**
- Create: `search/Reindexer.java`
- Test: `search/ReindexerTests.java`

**Interfaces:**
- Consumes: `ExpenseIndex.createVersionedIndex/bulkIndex/moveAlias/indicesBehindAlias/deleteIndex/apply` (Task 4)
- Produces: `Reindexer`(ES 모드에서만 빈 생성)
  - `record ReindexResult(String index, long indexed, int replayed)`
  - `ReindexResult reindex()`: `reindex(() -> {})`
  - 패키지 전용 `ReindexResult reindex(Runnable afterBulkLoad)`
    1. `T = SELECT now()`
    2. 새 버전은 현재 별칭 인덱스 이름의 번호 + 1이다. 별칭이 없으면 1이다.
    3. 메모가 있는 지출을 `id` 순으로 1,000건씩 읽어 bulk로 넣는다.
    4. `afterBulkLoad.run()`
    5. 별칭을 원자적으로 옮긴다.
    6. `created_at >= T`인 아웃박스의 `expense_id`들(처리 여부 무관)을 현재 행으로 `apply`한다.
    7. 옛 인덱스를 지운다.
  - `@Bean`이나 `ApplicationRunner`: `petgyebu.search.reindex-on-start=true`이면 기동 시 한 번 `reindex()`를 돌리고 결과를 info 로그(인덱스 이름, 건수)로 남긴다.
  - 저장소 쿼리 `ExpenseRepository.findWithMemoAfterId(long afterId, int limit)`: `memo IS NOT NULL ORDER BY id LIMIT`. 모든 사용자 대상이며 재색인 전용이다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.** ES 모드, PostgreSQL과 nori 컨테이너. 지출은 DB에 직접 넣어 아웃박스를 거치지 않는다.
```java
@Test void reindexMakesDirectlyInsertedRowsSearchable() // 직접 INSERT 3건 → reindex() → indexed 3, 검색 가능, 별칭 뒤 인덱스 1개(expenses_v1)
@Test void secondReindexMovesAliasAndDropsOld()         // 다시 reindex() → index "expenses_v2", indicesBehindAlias == [expenses_v2], expenses_v1 없음
@Test void changesDuringReindexAreReplayed()            // afterBulkLoad: 색인된 지출 하나를 DB에서 DELETE하고 search_outbox에 그 id INSERT → 끝나면 검색 0건, replayed 1
```
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --no-daemon --tests '*ReindexerTests'` → FAIL
- [ ] **Step 3: `Reindexer`와 저장소 쿼리를 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS. 이어서 `./gradlew test --no-daemon` 전체 → PASS
- [ ] **Step 5: 커밋한다.** `git commit -m "feat: add full memo search reindex with alias swap (experiment)"`

### Task 8: 측정 도구

**Files:**
- Modify: `perf/latency.sh`(ES 컨테이너 + toxiproxy 프록시 `es`), `perf/README.md`
- Create: `perf/seed-memos.sql`, `perf/search/queries.tsv`, `perf/search-quality.sh`, `perf/search-app.sh`, `perf/search-lag.sh`, `perf/search-outage.sh`
- Modify: `perf/k6/baseline.js`(액션 `search`)

**Interfaces:**
- `perf/latency.sh up`: 추가로 `petgyebu-perf-es`(`docker/elasticsearch/Dockerfile`로 빌드, 힙 512MB, 보안 끔)를 띄운다. 프록시 `es`는 `0.0.0.0:59201 → petgyebu-perf-es:9200`이고 호스트 직결 포트는 59200이다. `set`은 pg·redis·es 세 프록시에 같은 지연을 건다. `down`은 ES 컨테이너도 지운다.
- `perf/seed-memos.sql`: `perf/seed.sql` 뒤에 실행한다. 지출의 약 70%에 한국어 메모를 덮어쓴다.
  - 주제 7개: 사료, 간식, 병원, 예방접종, 모래, 장난감, 미용
  - 주제마다 표현 4~6개를 둔다. 붙여 쓴 형태("고양이사료값"), 조사·어미 변화("사료를 샀다", "샀어요"), 띄어쓰기 변형을 섞는다. 실제 상표명은 쓰지 않는다.
  - 측정 DB에만 `perf_memo_tag(expense_id bigint, tag text)`를 만들어 주제를 남긴다.
- `perf/search/queries.tsv`: 열은 `query<TAB>meaning_tag`, 약 20행이다. 주제어, 붙여 쓴 형태, 부분 문자열("료"), 어미 변화("샀다"), 주제 밖 단어를 포함한다. 뜻 정답이 없는 질의는 `meaning_tag`를 `-`로 둔다.
- `perf/search-quality.sh <uid> <출력.md>`
  - 질의마다 API로 모든 페이지를 받아 결과 ID 집합을 만든다.
  - 정답 두 가지
    - 뜻: `perf_memo_tag`에서 그 uid의 해당 tag
    - 글자: `memo ILIKE '%q%'`
  - 엔진 하나당 한 번 실행한다. 질의별 `found/missed/wrong`과 대표 예시(최대 3개)를 기준별 표로 쓴다. 엔진은 앱 설정에 따르며, 출력에 엔진 이름을 적는다(`PETGYEBU_SEARCH_ENGINE`을 인자로 받는다).
- `perf/search-app.sh <postgres|elasticsearch>`: `perf/stats-cache-app.sh`와 같은 방식이다. 캐시는 끄고, ES는 프록시 59201로 연결한다. elasticsearch 모드면 `PETGYEBU_SEARCH_REINDEX_ON_START=true`로 띄운다.
- `perf/search-lag.sh [N=50]`: 메모가 고유한 지출을 하나 만들고, 검색에 보일 때까지 50ms 간격으로 조회해 걸린 ms를 잰다. 이를 N번 반복한 뒤 p50·p95·max를 출력하고, 만든 지출을 지운다.
- `perf/search-outage.sh [N=100]`
  1. `docker stop petgyebu-perf-es`
  2. API로 N건 생성, N/4건 메모 수정, N/4건 삭제. 모든 응답이 2xx인지 확인한다.
  3. `docker start`, 대기 행이 0이 될 때까지 걸린 시간을 잰다.
  4. DB의 (id, memo)(메모 있는 것)와 ES 문서의 (id, memo) 집합을 비교해 차이 건수를 출력한다(0이어야 통과).
- k6 `search` 액션: `-e Q_SET=common|rare`, `TIER`. `queries.tsv`의 질의 중 무작위로 고른다.

- [ ] **Step 1: 스크립트를 작성하고 문법을 확인한다.** `bash -n perf/*.sh` → 오류 없음. `k6 inspect perf/k6/baseline.js` → 오류 없음
- [ ] **Step 2: 짧게 돌려 본다.** `perf/latency.sh up` → 앱(`perf/search-app.sh elasticsearch`) → `perf/seed.sql` → `perf/seed-memos.sql` → 앱 재시작(재색인) 순서로 준비한다. 이어서 `perf/search-quality.sh 100 /tmp/q.md`가 표를 출력하는지, `perf/search-lag.sh 5`가 숫자를 출력하는지 확인한다. 끝나면 `perf/latency.sh down`
- [ ] **Step 3: README를 갱신한다.** 파일 표와 "메모 검색 비교" 절에 위 순서를 적는다. 시드는 앱이 뜬 뒤에 넣고, ES 모드는 시드 후 재색인해야 한다는 점도 적는다.
- [ ] **Step 4: 커밋한다.** `git commit -m "chore: add memo search measurement tools (experiment)"`

### Task 9: 측정과 결과 문서

사용자와 단계별로 진행한다. 각 측정 전에 무엇을 돌리는지 알리고, 사용자가 직접 실행할 명령은 스크립트 경로로 준다.

**Files:**
- Create: `perf/results/<날짜>-memo-search.md`, `perf/results/<날짜>-memo-search/`(원본)

- [ ] **Step 1: 품질을 잰다.** 엔진별로 `search-quality.sh`를 heavy uid 100과 normal uid 10에 돌린다.
- [ ] **Step 2: 속도를 잰다.** `stats-run.sh` 방식으로 3라운드 × 지연(0, 2ms) × 엔진(postgres, elasticsearch) × 질의(common, rare)를 돌린다. postgres 모드는 `EXPLAIN`으로 trigram 인덱스 사용 여부를 기록한다.
- [ ] **Step 3: 반영 지연을 잰다.** ES 모드에서 `search-lag.sh 50`
- [ ] **Step 4: 쓰기 비용을 잰다.** k6 `create`를 두 모드에서 3회씩 돌려 p50·p95를 비교한다.
- [ ] **Step 5: 장애 복구를 확인한다.** `search-outage.sh 100`. 쓰기 실패 0, 차이 0, 따라잡은 시간을 기록한다.
- [ ] **Step 6: 결과 문서를 쓴다.**
  - 구성은 Redis 결과 문서와 같다(요약, 환경, 조건, 결과 표, 해석, 재현 방법, 확인하지 않은 것).
  - "설계 문서와 다른 점"(검색은 MVP 밖)을 적는다.
  - 토큰이 남지 않았는지 `grep -r eyJ`로 0건을 확인한다.
- [ ] **Step 7: 커밋한다.** `git commit -m "chore: measure memo search on PostgreSQL vs Elasticsearch (experiment)"`

---

## 완료 후

- `./gradlew test --no-daemon` 전체 통과
- qa-engineer 역할 독립 검토(karpathy-guidelines, 보안 검토 스킬 적용: 사용자 격리·로그)
- 실험용 Draft PR(기준 브랜치 `experiment/redis-stats-cache`, 머지하지 않음)
