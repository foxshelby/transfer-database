package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.config.TableRequest;
import io.github.foxshelby.transferdb.export.MissingColumnFilter;
import io.github.foxshelby.transferdb.meta.TableMeta;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A schema-wide WHERE must not abort the export just because some table lacks a column. */
class MissingColumnFilterTest {

    private static Map<String, TableMeta> metas() {
        Map<String, TableMeta> metas = new LinkedHashMap<>();
        TableMeta orders = SampleTables.orders();
        TableMeta orderItems = SampleTables.orderItems();
        metas.put(orders.name, orders);
        metas.put(orderItems.name, orderItems);
        return metas;
    }

    private static List<TableRequest> requests(String... names) {
        List<TableRequest> requests = new ArrayList<>();
        for (String name : names) {
            requests.add(new TableRequest(name));
        }
        return requests;
    }

    @Test
    void skipsOnlyTablesMissingTheReferencedColumn() {
        List<String> skipped = new ArrayList<>();
        // order_items has no created_at column, orders does.
        List<TableRequest> kept = MissingColumnFilter.apply(requests("orders", "order_items"),
                metas(), "created_at IS NOT NULL", skipped);

        assertEquals(List.of("orders"), kept.stream().map(t -> t.name).toList());
        assertEquals(List.of("order_items"), skipped);
    }

    @Test
    void keepsEverythingWhenEveryTableHasTheColumn() {
        List<String> skipped = new ArrayList<>();
        List<TableRequest> kept = MissingColumnFilter.apply(requests("orders", "order_items"),
                metas(), "id > 100", skipped);

        assertEquals(2, kept.size());
        assertTrue(skipped.isEmpty());
    }

    @Test
    void ignoresIdentifiersThatAreNoColumnAnywhere() {
        List<String> skipped = new ArrayList<>();
        // "unrelated_word" exists in no table: treat it as a keyword rather than skipping everything.
        List<TableRequest> kept = MissingColumnFilter.apply(requests("orders", "order_items"),
                metas(), "unrelated_word = 1", skipped);

        assertEquals(2, kept.size());
        assertTrue(skipped.isEmpty());
    }

    @Test
    void keepsTablesWithoutMetadata() {
        List<String> skipped = new ArrayList<>();
        List<TableRequest> kept = MissingColumnFilter.apply(requests("orders", "not_loaded"),
                metas(), "created_at IS NOT NULL", skipped);

        assertEquals(List.of("orders", "not_loaded"), kept.stream().map(t -> t.name).toList());
        assertTrue(skipped.isEmpty());
    }

    @Test
    void blankWhereChangesNothing() {
        List<String> skipped = new ArrayList<>();
        List<TableRequest> kept = MissingColumnFilter.apply(requests("orders", "order_items"),
                metas(), "   ", skipped);

        assertEquals(2, kept.size());
        assertTrue(skipped.isEmpty());
    }
}
