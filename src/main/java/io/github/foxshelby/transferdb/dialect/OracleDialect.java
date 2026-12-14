package io.github.foxshelby.transferdb.dialect;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Oracle target. Large LOB values are emitted as PL/SQL blocks with DBMS_LOB.WRITEAPPEND,
 * because a single Oracle SQL literal is limited to 4000 bytes.
 */
public final class OracleDialect extends AbstractDialect {

    private static final int BINARY_CHUNK = 1900;
    private static final int CLOB_CHUNK = 900;

    @Override
    public String id() {
        return "oracle";
    }

    @Override
    public String label() {
        return "Oracle";
    }

    @Override
    public String description() {
        return "Oracle 方言：NUMBER/VARCHAR2(n CHAR)/CLOB/BLOB，大字段自动使用 PL/SQL 分块写入。";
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
    public boolean supportsMultiRowInsert() {
        return false;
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
                return "BINARY_FLOAT";
            case "double":
            case "real":
                return "BINARY_DOUBLE";
            case "bit":
                return "NUMBER(20)";
            case "char":
                return column.charLength > 2000 ? "CLOB"
                        : "CHAR(" + Math.max(1, column.charLength) + " CHAR)";
            case "varchar":
                return column.charLength > 4000 ? "CLOB"
                        : "VARCHAR2(" + Math.max(1, column.charLength) + " CHAR)";
            case "tinytext":
            case "text":
            case "mediumtext":
            case "longtext":
                return "CLOB";
            case "enum":
            case "set":
                return "VARCHAR2(" + Math.max(1, column.charLength) + " CHAR)";
            case "binary":
            case "varbinary":
                return column.charLength > 2000 ? "BLOB" : "RAW(" + Math.max(1, column.charLength) + ")";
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
                return options.geometryAsText ? "CLOB" : "BLOB";
            case "date":
                return "DATE";
            case "datetime":
            case "timestamp": {
                int p = Math.min(9, Math.max(0, column.datetimePrecision));
                return p > 0 ? "TIMESTAMP(" + p + ")" : "TIMESTAMP";
            }
            case "time":
                return "VARCHAR2(18)";
            case "year":
                return "NUMBER(4)";
            case "json":
                return "CLOB";
            default:
                return "VARCHAR2(4000)";
        }
    }

    @Override
    protected String identityClause(ColumnMeta column) {
        return "GENERATED BY DEFAULT AS IDENTITY";
    }

    @Override
    public boolean defaultBeforeNotNull() {
        return true;
    }

    /**
     * Oracle 21c has no {@code DROP TABLE IF EXISTS}; an anonymous block plus a slash terminator is
     * understood by SQL*Plus and by most Oracle migration tools.
     */
    @Override
    public String dropTable(String qualifiedName, boolean ifExists) {
        if (!ifExists) {
            return super.dropTable(qualifiedName, false);
        }
        return "BEGIN\n"
                + "  EXECUTE IMMEDIATE 'DROP TABLE " + qualifiedName + "';\n"
                + "EXCEPTION\n"
                + "  WHEN OTHERS THEN\n"
                + "    IF SQLCODE != -942 THEN RAISE; END IF;\n"
                + "END;\n"
                + "/";
    }

    @Override
    public boolean supportsTransaction() {
        return true;
    }

    @Override
    public String beginTransaction() {
        // Oracle starts a transaction implicitly; DDL would commit anyway.
        return "";
    }

    @Override
    public String createSchema(String schema) {
        return null;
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
    public String preamble(ExportRequest request) {
        return "ALTER SESSION SET NLS_DATE_FORMAT = 'YYYY-MM-DD HH24:MI:SS';\n"
                + "ALTER SESSION SET NLS_TIMESTAMP_FORMAT = 'YYYY-MM-DD HH24:MI:SS.FF';\n"
                + "ALTER SESSION SET NLS_NUMERIC_CHARACTERS = '.,';\n";
    }

    @Override
    public String stringLiteral(String value, ColumnMeta column) {
        if (value == null) {
            return "NULL";
        }
        if (value.length() <= CLOB_CHUNK && utf8Length(value) <= 3500) {
            return "'" + escapeQuotes(value) + "'";
        }
        List<String> chunks = split(value, CLOB_CHUNK);
        List<String> parts = new ArrayList<>(chunks.size());
        for (String chunk : chunks) {
            parts.add("TO_CLOB('" + escapeQuotes(chunk) + "')");
        }
        return String.join(" || ", parts);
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
    public String dateTimeLiteral(java.time.LocalDateTime dateTime) {
        // Oracle's TIMESTAMP literal parsing understands the same textual form.
        return super.dateTimeLiteral(dateTime);
    }

    @Override
    public boolean needsLobRow(List<Object> values, List<ColumnMeta> columns) {
        for (int i = 0; i < values.size(); i++) {
            Object value = values.get(i);
            ColumnMeta column = columns.get(i);
            if (value instanceof byte[] bytes && column.isBinary() && bytes.length > BINARY_CHUNK) {
                return true;
            }
            if (value instanceof String text && utf8Length(text) > 3500) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String lobRowScript(String qualifiedName, List<ColumnMeta> columns, List<Object> values) {
        StringBuilder declare = new StringBuilder("DECLARE\n");
        StringBuilder insertColumns = new StringBuilder();
        StringBuilder insertValues = new StringBuilder();
        StringBuilder returning = new StringBuilder();
        List<String> into = new ArrayList<>();
        record Lob(int index, String variable, boolean binary) {
        }
        List<Lob> lobs = new ArrayList<>();
        int varNo = 0;

        for (int i = 0; i < columns.size(); i++) {
            ColumnMeta column = columns.get(i);
            Object value = values.get(i);
            if (i > 0) {
                insertColumns.append(", ");
                insertValues.append(", ");
            }
            insertColumns.append(quote(column.name));
            boolean large = value instanceof byte[] bytes && column.isBinary() && bytes.length > BINARY_CHUNK
                    || value instanceof String text && utf8Length(text) > 3500;
            if (large) {
                varNo++;
                String variable = "v" + varNo;
                boolean binary = column.isBinary();
                declare.append("  ").append(variable).append(' ').append(binary ? "BLOB" : "CLOB").append(";\n");
                insertValues.append(binary ? "EMPTY_BLOB()" : "EMPTY_CLOB()");
                if (returning.length() > 0) {
                    returning.append(", ");
                }
                returning.append(quote(column.name));
                into.add(variable);
                lobs.add(new Lob(i, variable, binary));
            } else {
                insertValues.append(literal(value, column));
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append(declare).append("BEGIN\n");
        sb.append("  INSERT INTO ").append(qualifiedName)
                .append(" (").append(insertColumns).append(") VALUES (").append(insertValues).append(')');
        if (!lobs.isEmpty()) {
            sb.append(" RETURNING ").append(returning).append(" INTO ").append(String.join(", ", into));
        }
        sb.append(";\n");
        for (Lob lob : lobs) {
            Object value = values.get(lob.index());
            if (lob.binary()) {
                byte[] bytes = (byte[]) value;
                for (int offset = 0; offset < bytes.length; offset += BINARY_CHUNK) {
                    int length = Math.min(BINARY_CHUNK, bytes.length - offset);
                    byte[] chunk = new byte[length];
                    System.arraycopy(bytes, offset, chunk, 0, length);
                    sb.append("  DBMS_LOB.WRITEAPPEND(").append(lob.variable()).append(", ")
                            .append(length).append(", HEXTORAW('").append(hex(chunk)).append("'));\n");
                }
            } else {
                String text = (String) value;
                for (String chunk : split(text, CLOB_CHUNK)) {
                    sb.append("  DBMS_LOB.WRITEAPPEND(").append(lob.variable()).append(", ")
                            .append(chunk.length()).append(", '").append(escapeQuotes(chunk)).append("');\n");
                }
            }
        }
        sb.append("END;\n/\n");
        return sb.toString();
    }

    private static List<String> split(String value, int size) {
        List<String> chunks = new ArrayList<>();
        for (int offset = 0; offset < value.length(); offset += size) {
            chunks.add(value.substring(offset, Math.min(value.length(), offset + size)));
        }
        if (chunks.isEmpty()) {
            chunks.add("");
        }
        return chunks;
    }

    private static int utf8Length(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
