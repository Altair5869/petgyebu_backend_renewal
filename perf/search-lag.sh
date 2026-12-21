#!/usr/bin/env bash
# 색인 지연: 고유 메모의 지출을 만들고 검색에 보일 때까지 50ms 간격으로 조회해 걸린 ms를 잰다. N번 반복해 p50·p95·max를 출력한다.
# 전제: 측정 환경과 앱(8090)이 떠 있고 시드 완료. 만든 지출은 지운다.
# 사용: perf/search-lag.sh [N=50]   (UID_=100 환경 변수로 사용자 변경)
set -euo pipefail
N=${1:-50}; UID_=${UID_:-100}
BASE=http://localhost:${PORT:-8090}/api/v1
TODAY=$(TZ=Asia/Seoul date +%Y-%m-%d)
now_ms() { perl -MTime::HiRes=time -e 'printf "%d\n", time*1000'; }
TOKEN=$(curl -sf -X POST "$BASE/auth/login/kakao" -H 'Content-Type: application/json' \
  -d "{\"credential\":\"ok:perf-$(printf %05d "$UID_")\"}" | jq -r .accessToken)
auth=(-H "Authorization: Bearer $TOKEN")

lags=()
for i in $(seq 1 "$N"); do
  tag="lagprobe$(now_ms)x$i"
  id=$(curl -sf -X POST "$BASE/expenses" "${auth[@]}" -H 'Content-Type: application/json' \
    -d "{\"amount\":1000,\"expenseDate\":\"$TODAY\",\"category\":\"CAFE\",\"memo\":\"$tag\"}" | jq -r .id)
  start=$(now_ms); lag=-1
  while [ $(( $(now_ms) - start )) -lt 30000 ]; do
    if [ "$(curl -sf "${auth[@]}" -G --data-urlencode "q=$tag" "$BASE/expenses/search" | jq .totalCount)" = 1 ]; then
      lag=$(( $(now_ms) - start )); break
    fi
    sleep 0.05
  done
  curl -sf -o /dev/null -X DELETE "${auth[@]}" "$BASE/expenses/$id"
  [ "$lag" -ge 0 ] || { echo "FAIL: $tag 30초 안에 검색되지 않음" >&2; exit 1; }
  lags+=("$lag")
done

sorted=($(printf '%s\n' "${lags[@]}" | sort -n))
pct() { echo "${sorted[$(( (N * $1 + 99) / 100 - 1 ))]}"; }
echo "search lag (n=$N, poll 50ms + 조회 시간 포함): p50=$(pct 50)ms p95=$(pct 95)ms max=${sorted[$((N-1))]}ms"
