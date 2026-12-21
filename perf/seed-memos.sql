-- 메모 검색 비교용 시드. 측정 전용 DB에만 실행한다. perf/seed.sql 뒤에, 앱이 뜬 뒤 실행한다.
-- 사용: docker exec -i petgyebu-perf-pg psql -U perf -d perf -f - < perf/seed-memos.sql
-- 지출의 약 70%에 한국어 메모(주제 7개 × 표현 4~6개)를 덮어쓰고 주제를 perf_memo_tag에 남긴다.
-- perf_memo_tag는 측정 DB에만 만든다(Flyway 마이그레이션에 두지 않는다). 실제 상표명은 쓰지 않는다.

\set ON_ERROR_STOP on

SELECT setseed(0.42);

CREATE TEMP TABLE perf_memo_topic(tag text, exprs text[]);
INSERT INTO perf_memo_topic VALUES
  ('사료', ARRAY['고양이사료값','사료를 샀다','사료 한 포대 샀어요','건식 사료 주문','습식사료 구매']),
  ('간식', ARRAY['간식 샀다','강아지간식값','고양이 간식을 샀어요','덴탈간식 구입','수제 간식 주문']),
  ('병원', ARRAY['동물병원 진료비','병원비 결제','병원에 다녀왔어요','진료 받고 약 샀다','동물 병원 검진','병원비 냈다']),
  ('예방접종', ARRAY['예방접종 맞았다','종합백신 접종비','예방 접종 했어요','광견병 접종','접종비 결제']),
  ('모래', ARRAY['고양이모래 구입','모래를 샀다','두부 모래 주문','화장실 모래 샀어요','응고형모래값']),
  ('장난감', ARRAY['장난감을 샀다','공 장난감 구입','낚싯대장난감값','장난감 사줬어요','삑삑이 장난감 주문']),
  ('미용', ARRAY['미용실 갔다','강아지 미용비','털 미용 했어요','목욕 미용 결제','셀프미용 도구 구입']);

CREATE TEMP TABLE perf_topic_ord AS
SELECT row_number() OVER (ORDER BY tag) - 1 AS n, tag, exprs FROM perf_memo_topic;

-- seed.sql 없이 다시 돌려도 이전 태그의 메모가 남지 않게 먼저 지운다.
DO $$ BEGIN
  IF to_regclass('perf_memo_tag') IS NOT NULL THEN
    UPDATE expenses SET memo = NULL WHERE id IN (SELECT expense_id FROM perf_memo_tag);
  END IF;
END $$;

DROP TABLE IF EXISTS perf_memo_tag;
CREATE TABLE perf_memo_tag (expense_id bigint PRIMARY KEY, tag text NOT NULL);

-- 오래된 실행의 대기 행이 잡음이 되지 않게 비운다. 시드 뒤에는 앱을 다시 띄워 전체 재색인한다.
TRUNCATE search_outbox;

CREATE TEMP TABLE perf_pick AS
SELECT e.id, t.tag, t.exprs[1 + floor(random() * array_length(t.exprs, 1))::int] AS memo
FROM expenses e
JOIN perf_topic_ord t ON t.n = e.id % 7
WHERE random() < 0.7;

UPDATE expenses e SET memo = p.memo FROM perf_pick p WHERE e.id = p.id;
INSERT INTO perf_memo_tag SELECT id, tag FROM perf_pick;

VACUUM ANALYZE expenses;

SELECT tag, count(*) AS expenses FROM perf_memo_tag GROUP BY tag ORDER BY tag;
