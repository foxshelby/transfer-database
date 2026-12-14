package io.github.foxshelby.transferdb.config;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-table export settings: a filter condition, an optional column subset and paging.
 */
public class TableRequest {
    public String name = "";
    /** Raw SQL condition appended as {@code WHERE ...}. Validated to be a single expression. */
    public String where = "";
    /** Column subset; empty/null means all exportable columns. */
    public List<String> columns = new ArrayList<>();
    /** Optional row limit. */
    public Long limit;
    /** Optional offset, only meaningful together with {@link #limit}. */
    public Long offset;
    /** Optional ORDER BY expression, without the keywords. */
    public String orderBy = "";

    public TableRequest() {
    }

    public TableRequest(String name) {
        this.name = name;
    }

    public boolean hasWhere() {
        return where != null && !where.isBlank();
    }

    /** Independent copy, so global filter merging never mutates the caller's request. */
    public TableRequest copy() {
        TableRequest copy = new TableRequest(name);
        copy.where = where;
        copy.columns = columns == null ? new ArrayList<>() : new ArrayList<>(columns);
        copy.limit = limit;
        copy.offset = offset;
        copy.orderBy = orderBy;
        return copy;
    }
}
