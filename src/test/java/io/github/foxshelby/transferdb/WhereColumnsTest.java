package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.util.WhereColumns;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WhereColumnsTest {

    @Test
    void skipsStringLiterals() {
        assertEquals(Set.of("status"), WhereColumns.referenced("status = 'deleted_at is null'"));
        assertEquals(Set.of("name"), WhereColumns.referenced("name = 'O''Reilly'"));
        assertEquals(Set.of("note"), WhereColumns.referenced("note = \"id > 100\""));
    }

    @Test
    void skipsKeywordsAndNumbers() {
        assertEquals(Set.of("id"), WhereColumns.referenced("id IS NOT NULL AND id BETWEEN 1 AND 100"));
        assertEquals(Set.of("status"), WhereColumns.referenced("status IN ('a','b')"));
        assertEquals(Set.of(), WhereColumns.referenced("1 = 1"));
    }

    @Test
    void skipsFunctionCallsButKeepsTheirArguments() {
        assertEquals(Set.of("created_at"), WhereColumns.referenced("DATE(created_at) = '2024-01-01'"));
        assertEquals(Set.of("updated_at"), WhereColumns.referenced("COALESCE(updated_at, CURRENT_TIMESTAMP) > 0"));
    }

    @Test
    void keepsBacktickQuotedIdentifiers() {
        assertEquals(Set.of("deleted_at"), WhereColumns.referenced("`deleted_at` IS NULL"));
    }

    @Test
    void lowerCasesAndDeduplicates() {
        assertEquals(Set.of("status"), WhereColumns.referenced("Status = 1 OR STATUS = 2"));
    }

    @Test
    void ignoresComments() {
        assertEquals(Set.of("id"), WhereColumns.referenced("id > 1 -- deleted_at is unrelated"));
        assertEquals(Set.of("id"), WhereColumns.referenced("id > 1 /* note = 2 */"));
    }

    @Test
    void blankExpressionHasNoColumns() {
        assertTrue(WhereColumns.referenced("").isEmpty());
        assertTrue(WhereColumns.referenced("   ").isEmpty());
        assertTrue(WhereColumns.referenced(null).isEmpty());
    }
}
