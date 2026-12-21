#!/usr/bin/env bash
# 검색 품질: 질의마다 모든 페이지를 받아 결과 ID 집합을 만들고 두 기준의 정답과 비교한다.
#   뜻 정답: perf_memo_tag에서 그 사용자의 해당 tag (meaning_tag가 '-'인 질의는 건너뜀)
#   글자 정답: memo ILIKE '%q%'
# 엔진 하나당 한 번 실행한다(엔진은 앱 설정을 따르고, 출력에 적는 이름은 세 번째 인자).
# 전제: 측정 환경과 앱(8090)이 떠 있고 perf/seed.sql·perf/seed-memos.sql 완료(ES 모드는 재색인 뒤).
# 사용: perf/search-quality.sh <uid> <출력.md> [engine=$PETGYEBU_SEARCH_ENGINE]
set -euo pipefail
UID_="${1:?uid}"; OUT="${2:?출력.md}"; ENGINE="${3:-${PETGYEBU_SEARCH_ENGINE:-unknown}}"
BASE=http://localhost:${PORT:-8090}/api/v1
QUERIES="$(dirname "$0")/search/queries.tsv"
psql_perf() { docker exec petgyebu-perf-pg psql -U perf -d perf -XAt "$@"; }
sqlq() { printf '%s' "$1" | sed "s/'/''/g"; }

TOKEN=$(curl -sf -X POST "$BASE/auth/login/kakao" -H 'Content-Type: application/json' \
  -d "{\"credential\":\"ok:perf-$(printf %05d "$UID_")\"}" | jq -r .accessToken)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT

# 질의의 모든 페이지 ID를 $tmp/got_raw에 모으고 첫 페이지의 totalCount를 TOTAL에 둔다
fetch_ids() {
  local cursor="" body; TOTAL=""; : > "$tmp/got_raw"
  while :; do
    local args=(-G --data-urlencode "q=$1" --data-urlencode "limit=50")
    [ -n "$cursor" ] && args+=(--data-urlencode "cursor=$cursor")
    body=$(curl -sf -H "Authorization: Bearer $TOKEN" "${args[@]}" "$BASE/expenses/search")
    [ -n "$TOTAL" ] || TOTAL=$(jq -r .totalCount <<<"$body")
    jq -r '.items[].id' <<<"$body" >> "$tmp/got_raw"
    cursor=$(jq -r '.nextCursor // empty' <<<"$body")
    [ -n "$cursor" ] || break
  done
  sort "$tmp/got_raw" > "$tmp/got"
}

# 받은 ID가 API의 totalCount와 맞는지(중복·누락 없음) 확인해 표시 문자열을 낸다
check() {
  local n uniq; n=$(wc -l < "$tmp/got_raw" | tr -d ' '); uniq=$(sort -u "$tmp/got_raw" | wc -l | tr -d ' ')
  if [ "$n" = "$uniq" ] && [ "$uniq" = "$TOTAL" ]; then echo OK; else echo "FAIL(total=$TOTAL ids=$n unique=$uniq)"; fi
}

# 예시 메모(최대 3개): ID 파일 → "메모1 / 메모2 / 메모3"
examples() {
  local ids; ids=$(head -3 "$1" | paste -sd, -)
  [ -n "$ids" ] || { echo "-"; return; }
  psql_perf -c "SELECT memo FROM expenses WHERE id IN ($ids) ORDER BY id" | paste -sd'/' - | sed 's#/# / #g'
}

row() { # label truth got check
  local found missed wrong
  found=$(comm -12 "$2" "$3" | wc -l | tr -d ' '); missed=$(comm -23 "$2" "$3" | wc -l | tr -d ' ')
  wrong=$(comm -13 "$2" "$3" | wc -l | tr -d ' ')
  comm -23 "$2" "$3" > "$tmp/missed"; comm -13 "$2" "$3" > "$tmp/wrong"
  echo "| $1 | $found | $missed | $wrong | $4 | $(examples "$tmp/missed") | $(examples "$tmp/wrong") |"
}

{
  echo "# 메모 검색 품질 (엔진: $ENGINE, uid $UID_)"
  echo
  echo "found = 정답 중 찾은 수, missed = 정답인데 못 찾음, wrong = 정답이 아닌데 나옴. 예시는 최대 3개. CHECK는 받은 ID 수·고유 수가 API totalCount와 같은지(FAIL이면 페이징 누락·중복)."
  echo
  header='| 질의 | found | missed | wrong | CHECK | missed 예시 | wrong 예시 |
| --- | --- | --- | --- | --- | --- | --- |'
  rows_m=""; rows_l=""
  while IFS=$'\t' read -r q tag; do
    fetch_ids "$q"; chk=$(check)
    psql_perf -c "SELECT id FROM expenses WHERE user_id = $UID_ AND memo ILIKE '%$(sqlq "$q" | sed 's/[%_\\]/\\&/g')%'" | sort > "$tmp/lit"
    rows_l+="$(row "$q" "$tmp/lit" "$tmp/got" "$chk")"$'\n'
    if [ "$tag" != "-" ]; then
      psql_perf -c "SELECT t.expense_id FROM perf_memo_tag t JOIN expenses e ON e.id = t.expense_id
                    WHERE e.user_id = $UID_ AND t.tag = '$(sqlq "$tag")'" | sort > "$tmp/mean"
      rows_m+="$(row "$q ($tag)" "$tmp/mean" "$tmp/got" "$chk")"$'\n'
    fi
  done < "$QUERIES"
  echo "## 뜻 기준 (perf_memo_tag)"; echo; echo "$header"; printf '%s' "$rows_m"; echo
  echo "## 글자 기준 (memo ILIKE '%q%')"; echo; echo "$header"; printf '%s' "$rows_l"
} > "$OUT"
echo "wrote $OUT"; cat "$OUT"
! grep -q "FAIL(" "$OUT" || { echo "CHECK FAIL 있음" >&2; exit 1; }
