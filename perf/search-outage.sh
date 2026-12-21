#!/usr/bin/env bash
# ES 장애 시나리오: ES를 멈추고 쓰기 N건(생성 N, 수정 N/4, 삭제 N/4)을 보낸 뒤 다시 켜서 따라잡는 시간과 DB·ES 차이를 잰다.
# 전제: 측정 환경과 앱(8090, ES 모드)이 떠 있고 시드·재색인 완료. 끝에서 만든 지출을 API로 지운다.
# 사용: perf/search-outage.sh [N=100]   (UID_=100 환경 변수로 사용자 변경)
set -euo pipefail
N=${1:-100}; UID_=${UID_:-100}
BASE=http://localhost:${PORT:-8090}/api/v1
ESD=http://127.0.0.1:59200
TODAY=$(TZ=Asia/Seoul date +%Y-%m-%d)
now_ms() { perl -MTime::HiRes=time -e 'printf "%d\n", time*1000'; }
psql_perf() { docker exec petgyebu-perf-pg psql -U perf -d perf -XAt "$@"; }
TOKEN=$(curl -sf -X POST "$BASE/auth/login/kakao" -H 'Content-Type: application/json' \
  -d "{\"credential\":\"ok:perf-$(printf %05d "$UID_")\"}" | jq -r .accessToken)
H=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json')
Q=$((N / 4)); bad=0
tmp=$(mktemp -d); trap 'rm -rf "$tmp"; docker start petgyebu-perf-es >/dev/null 2>&1 || true' EXIT

# 상태 코드가 2xx가 아니면 센다
call() { local code; code=$(curl -s -o "$tmp/body" -w '%{http_code}' "$@"); case "$code" in 2??) ;; *) bad=$((bad + 1)) ;; esac; }

echo "1) ES 중지"; docker stop petgyebu-perf-es >/dev/null
echo "2) 쓰기: 생성 $N, 수정 $Q, 삭제 $Q"
ids=()
for i in $(seq 1 "$N"); do
  call -X POST "$BASE/expenses" "${H[@]}" -d "{\"amount\":1000,\"expenseDate\":\"$TODAY\",\"category\":\"CAFE\",\"memo\":\"장애시험 $i\"}"
  ids+=("$(jq -r .id "$tmp/body")")
done
for i in $(seq 0 $((Q - 1))); do
  call -X PATCH "$BASE/expenses/${ids[$i]}" "${H[@]}" -d '{"memo":"장애시험 수정됨"}'
done
for i in $(seq $Q $((2 * Q - 1))); do
  call -X DELETE "$BASE/expenses/${ids[$i]}" "${H[@]}"
done
[ "$bad" = 0 ] && echo "  OK   모든 응답 2xx" || echo "  FAIL 2xx가 아닌 응답 $bad건"

echo "3) ES 시작 → 대기 행 0까지"
docker start petgyebu-perf-es >/dev/null
start=$(now_ms)
until curl -sf "$ESD/_cluster/health" >/dev/null; do sleep 0.5; done
echo "  ES 응답까지 $(( $(now_ms) - start ))ms"
until [ "$(psql_perf -c 'SELECT count(*) FROM search_outbox WHERE processed_at IS NULL')" = 0 ]; do
  [ $(( $(now_ms) - start )) -lt 300000 ] || { echo "  FAIL 5분 안에 따라잡지 못함" >&2; exit 1; }
  sleep 0.5
done
echo "  대기 행 0까지 $(( $(now_ms) - start ))ms (ES 시작 포함)"

echo "4) DB·ES 비교 (uid $UID_, 메모 있는 지출의 id·memo)"
curl -sf -X POST "$ESD/expenses/_refresh" >/dev/null
psql_perf -F $'\t' -c "SELECT id, memo FROM expenses WHERE user_id = $UID_ AND memo IS NOT NULL ORDER BY id" > "$tmp/db"
curl -sf "$ESD/expenses/_search" -H 'Content-Type: application/json' \
  -d "{\"size\":10000,\"query\":{\"term\":{\"user_id\":$UID_}},\"_source\":[\"id\",\"memo\"]}" |
  jq -r '.hits.hits[]._source | select(.memo != null) | [.id, .memo] | @tsv' | sort -n > "$tmp/es"
diffs=$(diff "$tmp/db" "$tmp/es" | grep -c '^[<>]' || true)
echo "  DB $(wc -l < "$tmp/db" | tr -d ' ')건, ES $(wc -l < "$tmp/es" | tr -d ' ')건, 차이 ${diffs}건"

# 만든 지출 중 남은 것을 API로 지운다(DB·ES 모두 줄어든다). 생성분 중 삭제하지 않은 것은 ids[0..Q-1]과 ids[2Q..N-1]
for i in "${!ids[@]}"; do
  [ "$i" -ge "$Q" ] && [ "$i" -lt $((2 * Q)) ] && continue
  curl -s -o /dev/null -X DELETE "$BASE/expenses/${ids[$i]}" "${H[@]}"
done
echo "  만든 지출 정리 완료"
[ "$diffs" = 0 ] && [ "$bad" = 0 ] && echo "PASS" || { echo "FAIL"; exit 1; }
