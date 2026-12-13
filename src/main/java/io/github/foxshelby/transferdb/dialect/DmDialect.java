package io.github.foxshelby.transferdb.dialect;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/** 达梦 DM8 target. */
public final class DmDialect extends AbstractDialect {

    @Override
    public String id() {
        return "dm";
    }

    @Override
    public String label() {
        return "达梦 DM8";
    }

    @Override
    public String description() {
        return "达梦方言：NUMBER/VARCHAR(n)/CLOB/BLOB，IDENTITY(1,1) 自增与 COMMENT ON 注释。";
    }

    @Override
    public boolean supportsUpsert() {
        return true;
    }

    @Override
    public boolean usesMergeUpsert() {
        return true;
    }

    @Override
    public String mergeUpsert(String qualifiedName, TableMeta table, List<ColumnMeta> columns,
                              List<Object> values) {
        if (table.primaryKey.isEmpty() || columns.isEmpty()) {
            return null;
        }
        for (String key : table.primaryKey) {
            boolean selected = false;
            for (ColumnMeta column : columns) {
                if (column.name.equalsIgnoreCase(key)) {
                    selected = true;
                    break;
                }
            }
            if (!selected) {
                return null;
            }
        }
        StringBuilder select = new StringBuilder("SELECT ");
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                select.append(", ");
            }
            select.append(literal(values.get(i), columns.get(i)))
                    .append(" AS ").append(quote(columns.get(i).name));
        }
        select.append(" FROM dual");
        StringBuilder sb = new StringBuilder("MERGE INTO ").append(qualifiedName)
                .append(" t USING (").append(select).append(") s ON (");
        for (int i = 0; i < table.primaryKey.size(); i++) {
            if (i > 0) {
                sb.append(" AND ");
            }
            String column = quote(table.primaryKey.get(i));
            sb.append("t.").append(column).append(" = s.").append(column);
        }
        sb.append(')');
        List<String> updates = new ArrayList<>();
        for (ColumnMeta column : columns) {
            if (!isPrimaryKey(table, column.name)) {
                updates.add("t." + quote(column.name) + " = s." + quote(column.name));
            }
        }
        if (!updates.isEmpty()) {
            sb.append(" WHEN MATCHED THEN UPDATE SET ").append(String.join(", ", updates));
        }
        List<String> names = new ArrayList<>(columns.size());
        for (ColumnMeta column : columns) {
            names.add(quote(column.name));
        }
        sb.append(" WHEN NOT MATCHED THEN INSERT (").append(String.join(", ", names)).append(") VALUES (");
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append("s.").append(quote(columns.get(i).name));
        }
        return sb.append(')').toString();
    }

    private static boolean isPrimaryKey(TableMeta table, String column) {
        for (String key : table.primaryKey) {
            if (key.equalsIgnoreCase(column)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int maxIdentifierLength() {
        return 128;
    }

    @Override
    public boolean supportsIfNotExists() {
        return false;
    }

    @Override
    public boolean supportsComments() {
        return true;
    }

    @Override
    public boolean supportsSchemas() {
        return true;
    }

    @Override
    public String columnType(ColumnMeta column, DdlOptions options) {
        int precision = Math.max(0, column.precision);
        int scale = Math.max(0, column.scale);
        int charLength = (int) Math.min(1_000_000L, Math.max(1L, column.charLength));
        switch (column.type()) {
            case "tinyint":
                return "NUMBER(3)";
            case "smallint":
                return "NUMBER(5)";
            case "mediumint":
                return "NUMBER(8)";
            case "int":
            case "integer":
                return "NUMBER(10)";
            case "bigint":
                return column.isUnsigned() ? "NUMBER(20)" : "NUMBER(19)";
            case "decimal":
            case "numeric":
                return "NUMBER(" + Math.max(1, precision) + "," + scale + ")";
            case "float":
                return "REAL";
            case "double":
            case "real":
                return "DOUBLE";
            case "bit":
                return "NUMBER(20)";
            case "char":
                return charLength > 8000 ? "CLOB" : "CHAR(" + charLength + ")";
            case "varchar":
                return charLength > 8000 ? "CLOB" : "VARCHAR(" + charLength + ")";
            case "tinytext":
            case "text":
            case "mediumtext":
            case "longtext":
            case "json":
                return "CLOB";
            case "enum":
            case "set":
                return "VARCHAR(" + charLength + ")";
            case "binary":
            case "varbinary":
                return charLength > 2000 ? "BLOB" : "RAW(" + charLength + ")";
            case "tinyblob":
            case "blob":
            case "mediumblob":
            case "longblob":
            case "geometry":
            case "point":
            case "linestring":
            case "polygon":
            case "multipoint":
            case "multilinestring":
            case "multipolygon":
            case "geometrycollection":
                return "BLOB";
            case "date":
                return "DATE";
            case "datetime":
            case "timestamp": {
                int p = Math.min(6, Math.max(0, column.datetimePrecision));
                return p > 0 ? "TIMESTAMP(" + p + ")" : "TIMESTAMP";
            }
            case "time":
                return "VARCHAR(18)";
            case "year":
                return "NUMBER(4)";
            default:
                return "VARCHAR(4000)";
        }
    }

    @Override
    protected String identityClause(ColumnMeta column) {
        return "IDENTITY(1,1)";
    }

    @Override
    public String createSchema(String schema) {
        // DM8 has no CREATE SCHEMA IF NOT EXISTS, and disql only recognises a schema definition
        // once it sees the "/" block terminator - without it the whole script is reported as
        // incomplete. A quoted name keeps lower-case schemas usable on case-sensitive instances.
        return "CREATE SCHEMA " + quote(schema) + ";\n/";
    }

    @Override
    public String dropTable(String qualifiedName, boolean ifExists) {
        // DM8 accepts DROP TABLE IF EXISTS, so re-running an exported script is safe even when
        // --if-not-exists is set and the table does not exist yet.
        return "DROP TABLE IF EXISTS " + qualifiedName + ";";
    }

    @Override
    public boolean supportsIdentityInsert() {
        return true;
    }

    @Override
    public String identityInsertOn(String qualifiedName) {
        return "SET IDENTITY_INSERT " + qualifiedName + " ON;";
    }

    @Override
    public String identityInsertOff(String qualifiedName) {
        return "SET IDENTITY_INSERT " + qualifiedName + " OFF;";
    }

    @Override
    public boolean supportsTransaction() {
        return true;
    }

    @Override
    public String beginTransaction() {
        return "";
    }

    @Override
    public String commitTransaction() {
        return "COMMIT;";
    }

    @Override
    protected boolean supportsOnUpdate() {
        return false;
    }

    @Override
    public List<String> comments(TableMeta table, String schema) {
        List<String> statements = new ArrayList<>();
        String qualified = qualify(schema, table.name);
        if (table.comment != null && !table.comment.isEmpty()) {
            statements.add("COMMENT ON TABLE " + qualified + " IS " + stringLiteral(table.comment, null) + ";");
        }
        for (ColumnMeta column : table.columns) {
            if (column.comment != null && !column.comment.isEmpty()) {
                statements.add("COMMENT ON COLUMN " + qualified + "." + quote(column.name) + " IS "
                        + stringLiteral(column.comment, column) + ";");
            }
        }
        return statements;
    }

    @Override
    public String binaryLiteral(byte[] data) {
        return "HEXTORAW('" + hex(data) + "')";
    }

    @Override
    public String bitLiteral(byte[] bytes, int bits) {
        return new BigInteger(1, bytes).toString();
    }

    @Override
    public String booleanLiteral(boolean value) {
        return value ? "1" : "0";
    }

    @Override
    public String preamble(ExportRequest request) {
        return "";
    }
}
