#!/usr/bin/env bash
# k6 한 번과 그 전후 pg_stat_statements calls 차이를 함께 저장한다. 측정 DB(perf/latency.sh up)에서만 쓴다.
# 사용: perf/stats-run.sh <출력 디렉터리> <이름> [k6 -e 옵션...]
#   예: perf/stats-run.sh perf/results/x same_2ms_r1 -e ENDPOINT=stats_current -e TIER=heavy -e LOGIN_USERS=1
# 결과: <이름>.json(k6 summary, setup_data 제거), <이름>.statements.txt(calls 차이, 많은 순)
set -euo pipefail

out="${1:?출력 디렉터리}"; name="${2:?이름}"; shift 2
psql_perf() { docker exec -i petgyebu-perf-pg psql -U perf -d perf -X -q "$@"; }
mkdir -p "$out"

psql_perf -c 'DROP TABLE IF EXISTS perf_stmt_before' \
  -c 'CREATE TABLE perf_stmt_before AS SELECT userid, dbid, queryid, calls FROM pg_stat_statements'

tmp="$(mktemp)"
k6 run --quiet --summary-export "$tmp" -e USERS="${USERS:-200}" -e VUS="${VUS:-10}" "$@" perf/k6/baseline.js
# summary의 setup_data에는 액세스 토큰이 있다
jq 'del(.setup_data)' "$tmp" > "$out/$name.json"
rm -f "$tmp"

# 측정 전 스냅숏에 없던 문장은 0에서 시작한 것으로 본다. 스냅숏·이 조회 자체는 perf_stmt_before로 걸러낸다.
psql_perf -P pager=off -c "
  SELECT a.calls - coalesce(b.calls, 0) AS calls_diff, regexp_replace(a.query, '\s+', ' ', 'g') AS query
  FROM pg_stat_statements a
  LEFT JOIN perf_stmt_before b USING (userid, dbid, queryid)
  WHERE a.calls - coalesce(b.calls, 0) > 0 AND a.query NOT LIKE '%perf_stmt_before%'
  ORDER BY 1 DESC" > "$out/$name.statements.txt"

jq -r --arg n "$name" '
  .metrics as $m
  | ($m["http_req_failed{phase:measure}"]) as $f
  | "\($n): reqs(all)=\($m.http_reqs.count) measure: reqs=\($f.passes + $f.fails) p95=\($m["http_req_duration{phase:measure}"]["p(95)"] | .*100|round/100)ms"
  + " p50=\($m["http_req_duration{phase:measure}"]["p(50)"] | .*100|round/100)ms"
  + " fail=\($m["http_req_failed{phase:measure}"].value) checks ok=\($m.checks.passes) fail=\($m.checks.fails)"' "$out/$name.json"
