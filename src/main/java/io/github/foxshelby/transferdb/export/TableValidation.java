package io.github.foxshelby.transferdb.export;

/** Result of comparing the source row count with the number of exported rows for one table. */
public final class TableValidation {

    public String table = "";
    /** Rows matching the table's WHERE/LIMIT/OFFSET/--max-rows, or -1 when counting failed. */
    public long expectedRows = -1;
    public long exportedRows;
    public boolean matched;
    /** Non-empty when the source count could not be read. */
    public String error = "";
}
