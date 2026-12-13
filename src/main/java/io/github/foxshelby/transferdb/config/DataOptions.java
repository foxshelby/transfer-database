package io.github.foxshelby.transferdb.config;

/**
 * Options controlling generated INSERT statements.
 */
public class DataOptions {
    /** Rows per multi-row INSERT statement (dialects without multi-row support always use 1). */
    public int batchSize = 500;
    /** Stop after this many rows per table; null/0 means unlimited. */
    public Long maxRowsPerTable;
    /** Emit COMMIT every N statements; 0 means one transaction per file. */
    public int commitEvery = 0;
    /** Wrap data in BEGIN/COMMIT where the dialect supports it. */
    public boolean transaction = true;
    /** Generate upsert statements (MySQL / PostgreSQL / SQLite / KingbaseES). */
    public boolean upsert = false;
    /** Add a column list to every INSERT (recommended). */
    public boolean includeColumnList = true;
    /** Disable FK checks / constraints while loading, where supported. */
    public boolean disableForeignKeys = true;
    /** After export, count the matching source rows and compare with the exported row count. */
    public boolean verify = true;
}
