package io.github.foxshelby.transferdb.dialect;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.ForeignKeyMeta;
import io.github.foxshelby.transferdb.meta.IndexMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * A target SQL dialect: identifier rules, type mapping, DDL rendering and literal escaping.
 */
public interface Dialect {

    String id();

    String label();

    String description();

    int maxIdentifierLength();

    boolean supportsMultiRowInsert();

    boolean supportsIfNotExists();

    boolean supportsComments();

    boolean supportsSchemas();

    boolean supportsTransaction();

    boolean supportsUpsert();

    boolean supportsIdentityInsert();

    /** SQLite requires foreign keys inside CREATE TABLE. */
    boolean foreignKeysInline();

    String defaultSchema();

    String quote(String identifier);

    String qualify(String schema, String table);

    // ------------------------------------------------------------------ DDL

    String columnType(ColumnMeta column, DdlOptions options);

    String columnDefinition(TableMeta table, ColumnMeta column, DdlOptions options);

    String createTable(TableMeta table, String schema, DdlOptions options);

    String dropTable(String qualifiedName, boolean ifExists);

    /** Oracle requires {@code DEFAULT ...} before {@code NOT NULL} on a column. */
    default boolean defaultBeforeNotNull() {
        return false;
    }

    String createSchema(String schema);

    List<String> comments(TableMeta table, String schema);

    String createIndex(String schema, TableMeta table, IndexMeta index, String indexName);

    String addForeignKey(String schema, TableMeta table, ForeignKeyMeta foreignKey, String constraintName);

    // ------------------------------------------------------------- preamble

    String preamble(ExportRequest request);

    String postamble(ExportRequest request);

    String beginTransaction();

    String commitTransaction();

    String identityInsertOn(String qualifiedName);

    String identityInsertOff(String qualifiedName);

    // ----------------------------------------------------------------- DML

    String insertPrefix(String qualifiedName, List<String> columns, TableMeta table, boolean upsert);

    String insertSuffix(TableMeta table, List<String> columns, boolean upsert);

    /**
     * True when upsert is rendered as one MERGE statement per row (Oracle / SQL Server / DM8)
     * instead of an INSERT with an upsert suffix.
     */
    default boolean usesMergeUpsert() {
        return false;
    }

    /**
     * One-row MERGE statement used when {@link #usesMergeUpsert()} is true. Returns null when the
     * table has no usable primary key (the caller then falls back to a plain INSERT).
     */
    default String mergeUpsert(String qualifiedName, TableMeta table, List<ColumnMeta> columns,
                               List<Object> values) {
        return null;
    }

    /** Renders a Java value (as produced by the MySQL reader) as a SQL literal. */
    String literal(Object value, ColumnMeta column);

    String stringLiteral(String value, ColumnMeta column);

    String binaryLiteral(byte[] data);

    String booleanLiteral(boolean value);

    String dateLiteral(LocalDate date);

    String timeLiteral(String time);

    String dateTimeLiteral(LocalDateTime dateTime);

    String bitLiteral(byte[] bytes, int bits);

    String decimalLiteral(BigDecimal value);

    /**
     * True when at least one value is too large for a plain SQL literal in this dialect and the
     * row must be written as a PL/SQL block (Oracle LOB handling).
     */
    default boolean needsLobRow(List<Object> values, List<ColumnMeta> columns) {
        return false;
    }

    /** PL/SQL block inserting exactly one row; only called when {@link #needsLobRow} is true. */
    default String lobRowScript(String qualifiedName, List<ColumnMeta> columns, List<Object> values) {
        return null;
    }

    /**
     * Statement that disables constraint checking for one table, or null when this dialect has no
     * per-table switch (MySQL/PostgreSQL/SQLite handle it in {@link #preamble}).
     */
    default String disableForeignKeyChecks(String qualifiedTable) {
        return null;
    }

    /** Counterpart of {@link #disableForeignKeyChecks}; re-enables checking for one table. */
    default String enableForeignKeyChecks(String qualifiedTable) {
        return null;
    }
}
