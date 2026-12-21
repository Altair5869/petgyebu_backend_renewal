#!/usr/bin/env bash
# 측정 DB 앞에 toxiproxy를 두어 DB 왕복 지연을 주입한다. 측정 전용이며 개발 DB를 건드리지 않는다.
# 사용: perf/latency.sh up | set <toxic ms> | down
#   up    측정 DB(호스트 55432)·Redis(호스트 56380)·ES(호스트 59200)와 프록시(55433 → DB, 56379 → Redis, 59201 → ES, API 127.0.0.1:8474)를 띄운다
#   set   세 프록시의 보내기 방향에 <ms> 지연 toxic을 건다. 0이면 지연을 없앤다. 실제 증가분은 README 보정값 참고
#   down  컨테이너와 네트워크를 볼륨까지 지운다
set -euo pipefail

NET=petgyebu-perf
PG=petgyebu-perf-pg
PROXY=petgyebu-perf-proxy
REDIS=petgyebu-perf-redis
REDIS_IMAGE=redis:7-alpine
ES=petgyebu-perf-es
ES_IMAGE=petgyebu-perf-es:nori
API=http://127.0.0.1:8474
TOXIPROXY_IMAGE=ghcr.io/shopify/toxiproxy:2.12.0

clear_toxics() {
  for p in pg redis es; do
    for t in up down; do
      curl -s -o /dev/null -X DELETE "$API/proxies/$p/toxics/latency_$t" || true
    done
  done
}

case "${1:-}" in
  up)
    docker network create "$NET" >/dev/null
    docker run -d --name "$PG" --network "$NET" --shm-size=256m \
      --tmpfs /var/lib/postgresql/data:rw,size=512m \
      -e POSTGRES_USER=perf -e POSTGRES_PASSWORD=perf -e POSTGRES_DB=perf \
      -p 127.0.0.1:55432:5432 postgres:16 \
      -c shared_preload_libraries=pg_stat_statements -c pg_stat_statements.track_utility=on >/dev/null
    docker run -d --name "$REDIS" --network "$NET" -p 127.0.0.1:56380:6379 "$REDIS_IMAGE" >/dev/null
    # 메모 검색 실험용 ES(nori 포함). 힙 512MB, 보안 끔, 인덱스 자동 생성 끔(앱이 별칭·인덱스를 직접 만든다)
    docker build -q -t "$ES_IMAGE" "$(dirname "$0")/../docker/elasticsearch" >/dev/null
    docker run -d --name "$ES" --network "$NET" -p 127.0.0.1:59200:9200 \
      -e discovery.type=single-node -e xpack.security.enabled=false -e action.auto_create_index=false \
      -e "ES_JAVA_OPTS=-Xms512m -Xmx512m" "$ES_IMAGE" >/dev/null
    docker run -d --name "$PROXY" --network "$NET" \
      -p 127.0.0.1:55433:55433 -p 127.0.0.1:56379:56379 -p 127.0.0.1:59201:59201 -p 127.0.0.1:8474:8474 "$TOXIPROXY_IMAGE" >/dev/null
    until docker exec "$PG" pg_isready -U perf -d perf -q; do sleep 1; done
    until curl -sf "$API/version" >/dev/null; do sleep 1; done
    for _ in $(seq 1 60); do curl -sf 127.0.0.1:59200/_cluster/health >/dev/null && break; sleep 2; done
    curl -sf 127.0.0.1:59200/_cluster/health >/dev/null || { echo "ES가 120초 안에 뜨지 않음. docker logs $ES 확인 후 down" >&2; exit 1; }
    curl -sf -X POST "$API/proxies" \
      -d "{\"name\":\"pg\",\"listen\":\"0.0.0.0:55433\",\"upstream\":\"$PG:5432\"}" >/dev/null
    curl -sf -X POST "$API/proxies" \
      -d "{\"name\":\"redis\",\"listen\":\"0.0.0.0:56379\",\"upstream\":\"$REDIS:6379\"}" >/dev/null
    curl -sf -X POST "$API/proxies" \
      -d "{\"name\":\"es\",\"listen\":\"0.0.0.0:59201\",\"upstream\":\"$ES:9200\"}" >/dev/null
    # 첫 기동은 initdb 뒤 한 번 재시작하므로 pg_isready 직후 연결이 끊길 수 있다. 될 때까지 다시 시도한다.
    until docker exec "$PG" psql -U perf -d perf -qc 'CREATE EXTENSION IF NOT EXISTS pg_stat_statements' 2>/dev/null; do sleep 1; done
    echo "up: db 127.0.0.1:55432 (proxy 55433), redis 127.0.0.1:56380 (proxy 56379), es 127.0.0.1:59200 (proxy 59201)"
    ;;
  set)
    ms="${2:?set <toxic ms>}"
    clear_toxics
    if [ "$ms" != 0 ]; then
      # 왕복 지연 전체를 보내기 방향 한쪽에 준다. 양방향에 나누면 toxic마다 타이머 오차(약 1ms)가
      # 더해져 설정값보다 크게 늘어난다. 실제 증가분은 README 절차의 psql \timing으로 확인해 기록한다.
      for p in pg redis es; do
        curl -sf -X POST "$API/proxies/$p/toxics" \
          -d "{\"name\":\"latency_up\",\"type\":\"latency\",\"stream\":\"upstream\",\"attributes\":{\"latency\":$ms}}" >/dev/null
      done
    fi
    echo "latency toxic: ${ms}ms"
    ;;
  down)
    docker rm -f -v "$PROXY" "$PG" "$REDIS" "$ES" >/dev/null 2>&1 || true
    docker network rm "$NET" >/dev/null 2>&1 || true
    echo "down"
    ;;
  *)
    echo "usage: $0 up | set <ms> | down" >&2
    exit 2
    ;;
esac
