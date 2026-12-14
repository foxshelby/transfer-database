package io.github.foxshelby.transferdb.dialect;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.math.BigInteger;
import java.util.List;

/** SQLite target: single INTEGER PRIMARY KEY AUTOINCREMENT column, no comments or schemas. */
public final class SqliteDialect extends AbstractDialect {

    @Override
    public String id() {
        return "sqlite";
    }

    @Override
    public String label() {
        return "SQLite";
    }

    @Override
    public String description() {
        return "SQLite 方言：INTEGER/REAL/NUMERIC/TEXT/BLOB，单列自增主键内联为 INTEGER PRIMARY KEY AUTOINCREMENT。";
    }

    @Override
    public int maxIdentifierLength() {
        return 255;
    }

    @Override
    public boolean supportsIfNotExists() {
        return true;
    }

    @Override
    public boolean supportsComments() {
        return false;
    }

    @Override
    public boolean supportsSchemas() {
        return false;
    }

    @Override
    public String qualify(String schema, String table) {
        // SQLite has no schemas; the "database" is just a file, so ignore the schema part.
        return quote(table);
    }

    @Override
    public boolean supportsUpsert() {
        return true;
    }

    @Override
    public boolean foreignKeysInline() {
        return true;
    }

    @Override
    public String columnType(ColumnMeta column, DdlOptions options) {
        switch (column.type()) {
            case "tinyint":
            case "smallint":
            case "mediumint":
            case "int":
            case "integer":
            case "bigint":
            case "bit":
            case "year":
                return "INTEGER";
            case "float":
            case "double":
            case "real":
                return "REAL";
            case "decimal":
            case "numeric":
                return "NUMERIC";
            case "char":
            case "varchar":
            case "tinytext":
            case "text":
            case "mediumtext":
            case "longtext":
            case "enum":
            case "set":
            case "json":
            case "date":
            case "datetime":
            case "timestamp":
            case "time":
                return "TEXT";
            case "geometry":
            case "point":
            case "linestring":
            case "polygon":
            case "multipoint":
            case "multilinestring":
            case "multipolygon":
            case "geometrycollection":
                return options.geometryAsText ? "TEXT" : "BLOB";
            default:
                return "BLOB";
        }
    }

    @Override
    public String createSchema(String schema) {
        return null;
    }

    @Override
    protected boolean inlinePrimaryKey(TableMeta table) {
        if (table.primaryKey.size() != 1) {
            return false;
        }
        ColumnMeta column = table.column(table.primaryKey.get(0));
        return column != null && column.isAutoIncrement() && column.isInteger();
    }

    @Override
    public String columnDefinition(TableMeta table, ColumnMeta column, DdlOptions options) {
        if (options.includeAutoIncrement && inlinePrimaryKey(table)
                && column.name.equals(table.primaryKey.get(0))) {
            return quote(column.name) + " INTEGER PRIMARY KEY AUTOINCREMENT";
        }
        return super.columnDefinition(table, column, options);
    }

    @Override
    public String addForeignKey(String schema, TableMeta table, io.github.foxshelby.transferdb.meta.ForeignKeyMeta foreignKey,
                                String constraintName) {
        return null;
    }

    @Override
    public String preamble(ExportRequest request) {
        return request.data != null && request.data.disableForeignKeys ? "PRAGMA foreign_keys = OFF;\n" : "";
    }

    @Override
    public String postamble(ExportRequest request) {
        return request.data != null && request.data.disableForeignKeys ? "PRAGMA foreign_keys = ON;\n" : "";
    }

    @Override
    public String beginTransaction() {
        return "BEGIN TRANSACTION;";
    }

    @Override
    public String commitTransaction() {
        return "COMMIT;";
    }

    @Override
    public String insertSuffix(TableMeta table, List<String> columns, boolean upsert) {
        if (!upsert || table.primaryKey.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" ON CONFLICT (");
        for (int i = 0; i < table.primaryKey.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quote(table.primaryKey.get(i)));
        }
        sb.append(") DO ");
        boolean onlyKeys = columns.stream().allMatch(table.primaryKey::contains);
        if (onlyKeys) {
            return sb.append("NOTHING").toString();
        }
        sb.append("UPDATE SET ");
        boolean first = true;
        for (String column : columns) {
            if (table.primaryKey.contains(column)) {
                continue;
            }
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(quote(column)).append(" = excluded.").append(quote(column));
        }
        return sb.toString();
    }

    @Override
    public String bitLiteral(byte[] bytes, int bits) {
        return new BigInteger(1, bytes).toString();
    }

    @Override
    public String booleanLiteral(boolean value) {
        return value ? "1" : "0";
    }
}
