#!/usr/bin/env bash
# 메모 검색 실험 앱을 측정 DB·ES 프록시(55433, 59201)에 붙여 8090에서 띄운다. 통계 캐시(Redis)는 끈 채로 둔다.
# 사용: [PORT=8090] perf/search-app.sh <postgres|elasticsearch> (perf/latency.sh up 뒤, PETGYEBU_JWT_SECRET 필요)
# elasticsearch 모드는 시작 때 전체 재색인한다. 시드는 앱이 뜬 뒤 넣고, 시드 뒤에는 앱을 다시 띄워 재색인한다.
set -euo pipefail
engine="${1:?postgres|elasticsearch}"
case "$engine" in postgres|elasticsearch) ;; *) echo "engine: postgres|elasticsearch" >&2; exit 2 ;; esac
cd "$(dirname "$0")/.."
export JAVA_TOOL_OPTIONS=-Xmx512m
export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55433/perf
export SPRING_DATASOURCE_USERNAME=perf SPRING_DATASOURCE_PASSWORD=perf
export SPRING_ELASTICSEARCH_URIS=http://127.0.0.1:59201
# 통계 캐시(Redis)는 이 실험에서 항상 끈다. 호출한 셸에 값이 있어도 무시한다.
unset PETGYEBU_STATS_CACHE_ENABLED
export PETGYEBU_SEARCH_ENGINE="$engine"
[ "$engine" = elasticsearch ] && export PETGYEBU_SEARCH_REINDEX_ON_START=true
export SPRING_DOCKER_COMPOSE_ENABLED=false SERVER_PORT="${PORT:-8090}"
exec ./gradlew bootTestRun --no-daemon
