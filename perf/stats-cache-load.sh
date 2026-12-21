#!/usr/bin/env bash
# 2026-12-17 기준선 "재현 방법" 4단계와 같은 순서로 Redis 캐시 버전을 측정한다.
# 사용: perf/stats-cache-load.sh <출력 디렉터리> (perf/latency.sh up, perf/stats-cache-app.sh, 시드 뒤)
# 추가: 매 실행 전 Redis FLUSHALL·통계 리셋(워밍업이 캐시를 채움), 실행 후 hits/misses 기록, Redis 왕복 지연 확인.
set -euo pipefail
cd "$(dirname "$0")/.."

O="${1:?출력 디렉터리}"
mkdir -p "$O/k6" "$O/latency" "$O/redis"
redis() { docker exec petgyebu-perf-redis redis-cli "$@"; }

calibrate() {  # $1=label: pg select 1 8회(README 방식) + redis PING 3초(min max avg samples)
  local pg rd
  pg=$(docker run --rm --network petgyebu-perf -e PGPASSWORD=perf postgres:16 \
    psql -h petgyebu-perf-proxy -p 55433 -U perf -d perf -c '\timing on' \
    -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' -c 'select 1' 2>/dev/null \
    | sed -n 's/^Time: \([0-9.]*\) ms.*/\1/p' | sort -n | tr '\n' ' ')
  rd=$(docker run --rm --network petgyebu-perf redis:7-alpine \
    sh -c 'timeout -s INT 3 redis-cli -h petgyebu-perf-proxy -p 56379 --latency --raw' || true)
  echo "$1 $(date +%H:%M:%S): pg $pg| redis(min max avg n) $rd" | tee -a "$O/latency/calibration.txt"
}

run() {  # $1=name, rest = k6 -e 옵션
  local name=$1; shift
  redis FLUSHALL >/dev/null; redis CONFIG RESETSTAT >/dev/null
  perf/stats-run.sh "$O/k6" "$name" "$@"
  redis INFO stats | grep -E '^keyspace_(hits|misses)' | tr -d '\r' > "$O/redis/$name.txt"
  echo "  redis: $(tr '\n' ' ' < "$O/redis/$name.txt") keys=$(redis DBSIZE)"
}

for r in 1 2 3; do
  echo "== round $r, load: $(sysctl -n vm.loadavg)" | tee -a "$O/latency/calibration.txt"
  for ms in 0 1; do
    perf/latency.sh set $ms
    lbl=$([ $ms = 0 ] && echo 0ms || echo 2ms)
    calibrate "set $ms r$r"
    run same_${lbl}_r$r  -e ENDPOINT=stats_current -e TIER=heavy -e LOGIN_USERS=1
    run mixed_${lbl}_r$r -e ENDPOINT=stats_mixed  -e TIER=all   -e LOGIN_USERS=200
  done
done
echo "== end, load: $(sysctl -n vm.loadavg)" | tee -a "$O/latency/calibration.txt"
