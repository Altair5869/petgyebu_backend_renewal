#!/usr/bin/env bash
# 메모 검색 속도·쓰기 비용을 한 엔진에 대해 잰다(perf/latency.sh up, perf/search-app.sh <engine>, 시드 뒤).
# 사용: perf/search-load.sh <출력 디렉터리> <postgres|elasticsearch> [search|create]
#   search(기본): 3라운드 × 지연(set 0, set 1 ≈ 2ms) × 질의(common, rare), TIER=normal
#   create: 지연 0에서 k6 create 3회. 끝나면 이번 실행이 만든 지출과 아웃박스 행을 측정 DB에서 지운다
#           (다음 엔진이 월 상한 1,000건에 닿지 않게. ES 문서는 남으니 ES 모드는 다시 띄우면 재색인된다).
set -euo pipefail
cd "$(dirname "$0")/.."

O="${1:?출력 디렉터리}"; engine="${2:?postgres|elasticsearch}"; mode="${3:-search}"
mkdir -p "$O/k6" "$O/latency"
psql_perf() { docker exec -i petgyebu-perf-pg psql -U perf -d perf -X -qAt "$@"; }

calibrate() {  # $1=label: pg select 1 8회, es 프록시 GET / 8회(ms), load average
  local pg es
  pg=$(docker run --rm --network petgyebu-perf -e PGPASSWORD=perf postgres:16 \
    psql -h petgyebu-perf-proxy -p 55433 -U perf -d perf -c '\timing on' \
    -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' 2>/dev/null \
    | sed -n 's/^Time: \([0-9.]*\) ms.*/\1/p' | sort -n | tr '\n' ' ')
  es=$(for _ in 1 2 3 4 5 6 7 8; do curl -s -o /dev/null -w '%{time_total}\n' http://127.0.0.1:59201/; done \
    | awk '{printf "%.2f ", $1*1000}')
  echo "$1 $(date +%H:%M:%S): pg $pg| es $es| load $(sysctl -n vm.loadavg)" | tee -a "$O/latency/calibration.txt"
}

case "$mode" in
  search)
    for r in 1 2 3; do
      for lat in 0 1; do
        perf/latency.sh set "$lat" >/dev/null
        label=$([ "$lat" = 0 ] && echo 0ms || echo 2ms)
        calibrate "${engine}_${label}_r$r"
        for q in common rare; do
          perf/stats-run.sh "$O/k6" "${engine}_${q}_${label}_r$r" -e ENDPOINT=search -e Q_SET="$q" -e TIER=normal
        done
      done
    done
    perf/latency.sh set 0 >/dev/null
    ;;
  create)
    perf/latency.sh set 0 >/dev/null
    calibrate "${engine}_create"
    for r in 1 2 3; do
      # 실행 전 최대 id 이후 행만 지운다(created_at은 앱 시계라 DB 시계와 어긋날 수 있다). k6가 실패하면 정리 없이 멈춘다
      max_id=$(psql_perf -c 'select coalesce(max(id), 0) from expenses')
      # 150명에게 무작위로 나눠 한 사용자의 이번 달 건수가 상한(1,000)에 닿지 않게 한다(VU마다 토큰 고정이면 약 20명에 몰려 409를 잰다)
      perf/stats-run.sh "$O/k6" "${engine}_create_r$r" -e ENDPOINT=create -e TIER=normal -e LOGIN_USERS=150 -e TOKEN_PICK=random
      sleep 3  # ES 모드: 작업자가 남은 아웃박스 행을 처리할 시간
      psql_perf -c "delete from search_outbox where expense_id > $max_id" -c "delete from expenses where id > $max_id"
    done
    ;;
  *) echo "mode: search|create" >&2; exit 2 ;;
esac
