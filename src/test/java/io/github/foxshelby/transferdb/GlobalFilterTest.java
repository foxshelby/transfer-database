package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.config.FilterOptions;
import io.github.foxshelby.transferdb.config.TableRequest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Global filter merging must only ever narrow what a per-table request already asks for. */
class GlobalFilterTest {

    @Test
    void appliesWhereToTableWithoutItsOwnCondition() {
        FilterOptions filter = new FilterOptions();
        filter.where = "deleted_at IS NULL";

        TableRequest table = new TableRequest("users");
        filter.applyTo(table);

        assertEquals("deleted_at IS NULL", table.where);
    }

    @Test
    void combinesGlobalAndPerTableWhereWithAnd() {
        FilterOptions filter = new FilterOptions();
        filter.where = "status = 'paid'";

        TableRequest table = new TableRequest("orders");
        table.where = "id > 100";
        filter.applyTo(table);

        assertEquals("(status = 'paid') AND (id > 100)", table.where);
    }

    @Test
    void takesSmallerLimitSoGlobalConditionNeverWidens() {
        FilterOptions filter = new FilterOptions();
        filter.limit = 100L;

        TableRequest tighter = new TableRequest("a");
        tighter.limit = 10L;
        filter.applyTo(tighter);
        assertEquals(10L, tighter.limit);

        TableRequest looser = new TableRequest("b");
        looser.limit = 5000L;
        filter.applyTo(looser);
        assertEquals(100L, looser.limit);

        TableRequest none = new TableRequest("c");
        filter.applyTo(none);
        assertEquals(100L, none.limit);
    }

    @Test
    void perTableOrderByWins() {
        FilterOptions filter = new FilterOptions();
        filter.orderBy = "id DESC";

        TableRequest own = new TableRequest("a");
        own.orderBy = "created_at ASC";
        filter.applyTo(own);
        assertEquals("created_at ASC", own.orderBy);

        TableRequest inherited = new TableRequest("b");
        filter.applyTo(inherited);
        assertEquals("id DESC", inherited.orderBy);
    }

    @Test
    void keepsPerTableOffsetAndIgnoresBlankGlobal() {
        FilterOptions filter = new FilterOptions();
        filter.where = "   ";
        filter.offset = 20L;

        TableRequest table = new TableRequest("a");
        table.offset = 5L;
        filter.applyTo(table);

        assertEquals("", table.where);
        assertEquals(5L, table.offset);
    }

    @Test
    void emptyFilterIsReportedAsEmpty() {
        assertTrue(new FilterOptions().isEmpty());

        FilterOptions filter = new FilterOptions();
        filter.where = "id > 1";
        assertTrue(!filter.isEmpty());
    }

    @Test
    void copyIsIndependentSoMergingNeverMutatesTheCaller() {
        TableRequest original = new TableRequest("users");
        original.where = "id > 1";
        original.columns = List.of("id", "name");
        original.limit = 5L;

        TableRequest copy = original.copy();
        new FilterOptions().applyTo(copy);

        assertEquals("id > 1", copy.where);
        assertEquals(5L, copy.limit);
        assertEquals(List.of("id", "name"), copy.columns);
        assertNull(new TableRequest("x").limit);
    }
}
