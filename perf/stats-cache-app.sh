#!/usr/bin/env bash
# 캐시를 켠 앱을 측정 DB·Redis 프록시(55433, 56379)에 붙여 8090에서 띄운다. perf/README의 앱 실행 + Redis 설정.
# 사용: perf/stats-cache-app.sh (perf/latency.sh up 뒤, PETGYEBU_JWT_SECRET 필요). 시드는 앱이 뜬 뒤 넣는다.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_TOOL_OPTIONS=-Xmx512m
export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55433/perf
export SPRING_DATASOURCE_USERNAME=perf SPRING_DATASOURCE_PASSWORD=perf
export SPRING_DATA_REDIS_HOST=127.0.0.1 SPRING_DATA_REDIS_PORT=56379
export PETGYEBU_STATS_CACHE_ENABLED=true
export SPRING_DOCKER_COMPOSE_ENABLED=false SERVER_PORT=8090
exec ./gradlew bootTestRun --no-daemon
