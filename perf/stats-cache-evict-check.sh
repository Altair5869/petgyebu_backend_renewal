#!/usr/bin/env bash
# 월 통계 캐시 무효화 직접 확인: 조회(캐시 채움) → 지출 추가 → 키 삭제·재계산 확인 → 그 지출 삭제 → 다시 확인.
# 전제: perf/latency.sh up + 시드 완료, 앱이 8090에서 PETGYEBU_STATS_CACHE_ENABLED=true로 떠 있음.
# 사용: perf/stats-cache-evict-check.sh [uid=100]
set -euo pipefail

UID_=${1:-100}
BASE=http://localhost:8090/api/v1
MONTH=$(TZ=Asia/Seoul date +%Y-%m)
TODAY=$(TZ=Asia/Seoul date +%Y-%m-%d)
KEY="stats:$UID_"
fail=0

redis() { docker exec petgyebu-perf-redis redis-cli "$@"; }
calls() {
  docker exec petgyebu-perf-pg psql -U perf -d perf -XAtc \
    "SELECT coalesce(sum(calls),0) FROM pg_stat_statements WHERE query LIKE 'SELECT category, amount FROM expenses%'"
}
state() { echo "  [$1] redis $KEY: exists=$(redis EXISTS "$KEY") ttl=$(redis TTL "$KEY") | DB 지출 조회 누적=$(calls)"; }
stats() { curl -sf -H "Authorization: Bearer $TOKEN" "$BASE/months/$MONTH/stats"; }
check() { if [ "$2" = "$3" ]; then echo "  OK   $1 ($2)"; else echo "  FAIL $1: 기대 $3, 실제 $2"; fail=1; fi; }

TOKEN=$(curl -sf -X POST "$BASE/auth/login/kakao" -H 'Content-Type: application/json' \
  -d "{\"credential\":\"ok:perf-$(printf %05d "$UID_")\"}" | jq -r .accessToken)

echo "1) 통계 조회로 캐시 채우기 (uid $UID_, $MONTH)"
before=$(stats); n0=$(jq .expenseCount <<<"$before"); s0=$(jq .spentAmount <<<"$before")
echo "  건수=$n0 합계=$s0"
c0=$(calls); state "조회 후"
check "키가 생김" "$(redis EXISTS "$KEY")" 1

echo "2) 지출 4500원 추가"
ID=$(curl -sf -X POST "$BASE/expenses" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"amount\":4500,\"expenseDate\":\"$TODAY\",\"category\":\"CAFE\",\"memo\":\"evict-check\"}" | jq -r .id)
echo "  id=$ID"; state "추가 후"
check "추가 뒤 키 삭제" "$(redis EXISTS "$KEY")" 0

echo "3) 다시 조회 → DB에서 재계산되어야 함"
after=$(stats); state "재조회 후"
check "건수 +1" "$(jq .expenseCount <<<"$after")" $((n0 + 1))
check "합계 +4500" "$(jq .spentAmount <<<"$after")" $((s0 + 4500))
check "DB 조회 +1" "$(calls)" $((c0 + 1))

echo "4) 추가한 지출 삭제"
curl -sf -o /dev/null -X DELETE -H "Authorization: Bearer $TOKEN" "$BASE/expenses/$ID"
state "삭제 후"
check "삭제 뒤 키 삭제" "$(redis EXISTS "$KEY")" 0

echo "5) 다시 조회 → 원래 값으로 돌아와야 함"
final=$(stats); state "재조회 후"
check "건수 원복" "$(jq .expenseCount <<<"$final")" "$n0"
check "합계 원복" "$(jq .spentAmount <<<"$final")" "$s0"
check "DB 조회 +2" "$(calls)" $((c0 + 2))

[ "$fail" = 0 ] && echo "결과: 전부 통과" || { echo "결과: 실패 있음"; exit 1; }
