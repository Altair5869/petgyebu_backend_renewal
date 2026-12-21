package org.altair.petgyebu_backend_renewal.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Conflicts;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.altair.petgyebu_backend_renewal.expense.Category;
import org.altair.petgyebu_backend_renewal.expense.Expense;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

// 메모 검색용 ES 인덱스(별칭 expenses). 메모 텍스트는 로그와 예외 메시지에 넣지 않는다.
@Component
@ConditionalOnProperty(name = "petgyebu.search.engine", havingValue = "elasticsearch")
public class ExpenseIndex {

    public static final String ALIAS = "expenses";

    private final ElasticsearchClient client;
    // 한 번 성공하면 되돌리지 않는다. 밖에서 인덱스를 지우면 재시작해야 하고, 그동안 대기 행은 그대로 남는다.
    private volatile boolean ensured;

    public ExpenseIndex(ElasticsearchClient client) {
        this.client = client;
    }

    // 시작 직후 작업자와 겹쳐 둘 다 만들지 않게 synchronized. 별칭이 없을 때만 만든다. 성공하면 기억해 이후 호출은 ES를 부르지 않는다.
    public synchronized void ensureIndex() throws IOException {
        if (ensured) {
            return;
        }
        if (!client.indices().existsAlias(a -> a.name(ALIAS)).value()) {
            String index = createVersionedIndex(1);
            moveAlias(index);
        }
        ensured = true;
    }

    public String createVersionedIndex(int version) throws IOException {
        String name = "expenses_v" + version;
        try (InputStream json = getClass().getResourceAsStream("/search/expenses-index.json")) {
            client.indices().create(c -> c.index(name).withJson(json));
        }
        return name;
    }

    public void apply(List<Expense> upserts, Collection<Long> deletes) throws IOException {
        if (upserts.isEmpty() && deletes.isEmpty()) {
            return; // ES는 빈 bulk 본문을 거절한다.
        }
        BulkRequest.Builder bulk = new BulkRequest.Builder();
        for (Expense e : upserts) {
            if (e.memo() == null || e.memo().isBlank()) {
                bulk.operations(o -> o.delete(d -> d.index(ALIAS).id(String.valueOf(e.id()))));
            } else {
                bulk.operations(o -> o.index(i -> i.index(ALIAS).id(String.valueOf(e.id())).document(document(e))));
            }
        }
        for (Long id : deletes) {
            bulk.operations(o -> o.delete(d -> d.index(ALIAS).id(String.valueOf(id))));
        }
        send(bulk);
    }

    // 재색인용. 별칭이 아니라 지정한 인덱스에 쓴다. 메모가 비어 있는 행은 건너뛴다.
    public void bulkIndex(String index, List<Expense> rows) throws IOException {
        BulkRequest.Builder bulk = new BulkRequest.Builder();
        int count = 0;
        for (Expense e : rows) {
            if (e.memo() != null && !e.memo().isBlank()) {
                bulk.operations(o -> o.index(i -> i.index(index).id(String.valueOf(e.id())).document(document(e))));
                count++;
            }
        }
        if (count > 0) {
            send(bulk);
        }
    }

    public void deleteUser(long userId) throws IOException {
        client.deleteByQuery(d -> d.index(ALIAS).conflicts(Conflicts.Proceed)
                .query(q -> q.term(t -> t.field("user_id").value(userId))));
    }

    public void moveAlias(String toIndex) throws IOException {
        List<String> current = indicesBehindAlias();
        client.indices().updateAliases(u -> {
            for (String old : current) {
                if (!old.equals(toIndex)) {
                    u.actions(a -> a.remove(r -> r.index(old).alias(ALIAS)));
                }
            }
            return u.actions(a -> a.add(x -> x.index(toIndex).alias(ALIAS)));
        });
    }

    public List<String> indicesBehindAlias() throws IOException {
        if (!client.indices().existsAlias(a -> a.name(ALIAS)).value()) {
            return List.of();
        }
        return new ArrayList<>(client.indices().getAlias(g -> g.name(ALIAS)).aliases().keySet());
    }

    public void deleteIndex(String index) throws IOException {
        client.indices().delete(d -> d.index(index));
    }

    public void refreshForTest() throws IOException {
        client.indices().refresh(r -> r.index(ALIAS));
    }

    public MemoSearchEngine.Result search(long userId, MemoSearchQuery q, SearchCursor after, int limit)
            throws IOException {
        SearchResponse<Map> response = client.search(s -> {
            s.index(ALIAS).size(limit).trackTotalHits(t -> t.enabled(true))
                    .query(query -> query.bool(b -> b
                            .filter(f -> f.term(t -> t.field("user_id").value(userId)))
                            .must(m -> m.match(mm -> mm.field("memo").query(q.text()).operator(Operator.And)))))
                    .sort(so -> so.field(f -> f.field("expense_date").order(SortOrder.Desc)))
                    .sort(so -> so.field(f -> f.field("id").order(SortOrder.Desc)))
                    .aggregations("total", a -> a.sum(su -> su.field("amount")));
            if (after != null) {
                s.searchAfter(FieldValue.of(after.expenseDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()),
                        FieldValue.of(after.id()));
            }
            return s;
        }, Map.class);

        List<Expense> items = response.hits().hits().stream().map(h -> toExpense(h.source())).toList();
        long count = response.hits().total() == null ? items.size() : response.hits().total().value();
        long amount = Math.round(response.aggregations().get("total").sum().value());
        return new MemoSearchEngine.Result(items, count, amount);
    }

    private void send(BulkRequest.Builder bulk) throws IOException {
        BulkResponse response = client.bulk(bulk.build());
        if (!response.errors()) {
            return;
        }
        for (BulkResponseItem item : response.items()) {
            // 문서가 없는 delete(not_found)는 error 없이 result만 NotFound다. error가 있으면 모두 실패다.
            if (item.error() != null) {
                throw new IllegalStateException("bulk 반영 실패: expenseId=" + item.id() + ", status=" + item.status());
            }
        }
    }

    private static Map<String, Object> document(Expense e) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("id", e.id());
        doc.put("user_id", e.userId());
        doc.put("expense_date", e.expenseDate().toString());
        doc.put("amount", e.amount());
        doc.put("category", e.category() == null ? null : e.category().name());
        doc.put("memo", e.memo());
        return doc;
    }

    private static Expense toExpense(Map<?, ?> s) {
        Object category = s.get("category");
        return new Expense(((Number) s.get("id")).longValue(), ((Number) s.get("user_id")).longValue(),
                ((Number) s.get("amount")).longValue(), LocalDate.parse((String) s.get("expense_date")),
                category == null ? null : Category.valueOf((String) category), (String) s.get("memo"),
                null, null, null);
    }
}
