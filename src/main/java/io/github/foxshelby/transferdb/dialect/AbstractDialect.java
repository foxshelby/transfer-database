package io.github.foxshelby.transferdb.dialect;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.ForeignKeyMeta;
import io.github.foxshelby.transferdb.meta.IndexMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Shared SQL rendering logic. Subclasses only need to describe their type mapping and the
 * handful of syntax differences (identity columns, comments, quoting, literals).
 */
public abstract class AbstractDialect implements Dialect {

    private static final Pattern CURRENT_TIMESTAMP = Pattern.compile(
            "^(current_timestamp|now|localtime|localtimestamp)\\s*(\\(\\s*\\d*\\s*\\))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMERIC = Pattern.compile("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?");
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE_TIME_MICROS =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS");

    @Override
    public String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    @Override
    public String qualify(String schema, String table) {
        if (schema == null || schema.isBlank()) {
            return quote(table);
        }
        return quote(schema) + "." + quote(table);
    }

    @Override
    public String defaultSchema() {
        return "";
    }

    @Override
    public boolean supportsTransaction() {
        return true;
    }

    @Override
    public boolean supportsUpsert() {
        return false;
    }

    @Override
    public boolean supportsIdentityInsert() {
        return false;
    }

    @Override
    public boolean foreignKeysInline() {
        return false;
    }

    @Override
    public String beginTransaction() {
        return "BEGIN;";
    }

    @Override
    public String commitTransaction() {
        return "COMMIT;";
    }

    @Override
    public String identityInsertOn(String qualifiedName) {
        return null;
    }

    @Override
    public String identityInsertOff(String qualifiedName) {
        return null;
    }

    // ------------------------------------------------------------------ DDL

    @Override
    public String columnDefinition(TableMeta table, ColumnMeta column, DdlOptions options) {
        StringBuilder sb = new StringBuilder(quote(column.name)).append(' ').append(columnType(column, options));
        if (options.includeAutoIncrement && column.autoIncrement) {
            String identity = identityClause(column);
            if (identity != null && !identity.isBlank()) {
                sb.append(' ').append(identity);
            }
        }
        String def = defaultClause(column, options);
        boolean defaultFirst = defaultBeforeNotNull() && !def.isBlank();
        if (defaultFirst) {
            sb.append(' ').append(def);
        }
        if (!column.nullable) {
            sb.append(" NOT NULL");
        }
        if (!defaultFirst && !def.isBlank()) {
            sb.append(' ').append(def);
        }
        String extra = extraColumnClause(column);
        if (!extra.isBlank()) {
            sb.append(' ').append(extra);
        }
        if (options.includeComments && supportsComments()) {
            String inline = inlineColumnComment(column);
            if (!inline.isBlank()) {
                sb.append(' ').append(inline);
            }
        }
        return sb.toString();
    }

    /** Dialect specific clause placed after DEFAULT, e.g. MySQL ON UPDATE CURRENT_TIMESTAMP. */
    protected String extraColumnClause(ColumnMeta column) {
        return "";
    }

    /** Inline column COMMENT, only MySQL/MariaDB use this. */
    protected String inlineColumnComment(ColumnMeta column) {
        return "";
    }

    protected String identityClause(ColumnMeta column) {
        return "";
    }

    protected String tableSuffix(TableMeta table, DdlOptions options) {
        return "";
    }

    protected boolean inlinePrimaryKey(TableMeta table) {
        return false;
    }

    @Override
    public String createTable(TableMeta table, String schema, DdlOptions options) {
        StringBuilder sb = new StringBuilder("CREATE TABLE ");
        if (options.ifNotExists && supportsIfNotExists()) {
            sb.append("IF NOT EXISTS ");
        }
        sb.append(qualify(schema, table.name)).append(" (\n  ");
        List<String> definitions = new ArrayList<>();
        for (ColumnMeta column : table.columns) {
            if (column.isGenerated()) {
                continue;
            }
            definitions.add(columnDefinition(table, column, options));
        }
        if (!table.primaryKey.isEmpty() && !inlinePrimaryKey(table)) {
            definitions.add("PRIMARY KEY (" + joinQuoted(table.primaryKey) + ")");
        }
        if (foreignKeysInline() && options.includeForeignKeys) {
            for (ForeignKeyMeta fk : table.foreignKeys) {
                definitions.add(foreignKeyClause(fk, schema));
            }
        }
        sb.append(String.join(",\n  ", definitions));
        sb.append("\n)").append(tableSuffix(table, options)).append(';');
        return sb.toString();
    }

    protected String foreignKeyClause(ForeignKeyMeta fk, String schema) {
        StringBuilder sb = new StringBuilder("FOREIGN KEY (").append(joinQuoted(fk.columns)).append(")");
        sb.append(" REFERENCES ").append(qualify(schema, fk.referencedTable))
                .append(" (").append(joinQuoted(fk.referencedColumns)).append(")");
        if (supportsOnUpdate() && !isNoAction(fk.onUpdate)) {
            sb.append(" ON UPDATE ").append(fk.onUpdate);
        }
        if (!isNoAction(fk.onDelete)) {
            sb.append(" ON DELETE ").append(fk.onDelete);
        }
        return sb.toString();
    }

    protected boolean supportsOnUpdate() {
        return true;
    }

    private static boolean isNoAction(String action) {
        return action == null || action.isBlank() || action.equalsIgnoreCase("NO ACTION");
    }

    @Override
    public String dropTable(String qualifiedName, boolean ifExists) {
        return "DROP TABLE " + (ifExists ? "IF EXISTS " : "") + qualifiedName + ";";
    }

    @Override
    public String postamble(ExportRequest request) {
        return "";
    }

    @Override
    public boolean supportsMultiRowInsert() {
        return true;
    }

    @Override
    public String createSchema(String schema) {
        return null;
    }

    @Override
    public List<String> comments(TableMeta table, String schema) {
        return List.of();
    }

    protected boolean supportsFullText() {
        return false;
    }

    protected boolean supportsSpatial() {
        return false;
    }

    protected boolean supportsIndexPrefix() {
        return false;
    }

    @Override
    public String createIndex(String schema, TableMeta table, IndexMeta index, String indexName) {
        if (index.isFullText() && !supportsFullText()) {
            return null;
        }
        if (index.isSpatial() && !supportsSpatial()) {
            return null;
        }
        StringBuilder sb = new StringBuilder("CREATE ");
        if (index.unique) {
            sb.append("UNIQUE ");
        }
        if (index.isFullText()) {
            sb.append("FULLTEXT ");
        }
        sb.append("INDEX ").append(quote(indexName)).append(" ON ")
                .append(qualify(schema, table.name)).append(" (");
        for (int i = 0; i < index.columns.size(); i++) {
            IndexMeta.IndexColumn c = index.columns.get(i);
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quote(c.name()));
            if (c.prefixLength() != null && supportsIndexPrefix()) {
                sb.append('(').append(c.prefixLength()).append(')');
            }
        }
        sb.append(");");
        return sb.toString();
    }

    @Override
    public String addForeignKey(String schema, TableMeta table, ForeignKeyMeta foreignKey, String constraintName) {
        if (foreignKeysInline()) {
            return null;
        }
        StringBuilder sb = new StringBuilder("ALTER TABLE ").append(qualify(schema, table.name))
                .append(" ADD CONSTRAINT ").append(quote(constraintName))
                .append(" FOREIGN KEY (").append(joinQuoted(foreignKey.columns)).append(")")
                .append(" REFERENCES ").append(qualify(schema, foreignKey.referencedTable))
                .append(" (").append(joinQuoted(foreignKey.referencedColumns)).append(")");
        if (supportsOnUpdate() && !isNoAction(foreignKey.onUpdate)) {
            sb.append(" ON UPDATE ").append(foreignKey.onUpdate);
        }
        if (!isNoAction(foreignKey.onDelete)) {
            sb.append(" ON DELETE ").append(foreignKey.onDelete);
        }
        sb.append(';');
        return sb.toString();
    }

    // --------------------------------------------------------------- defaults

    protected String defaultClause(ColumnMeta column, DdlOptions options) {
        String raw = column.defaultValue;
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.isEmpty() || value.equalsIgnoreCase("NULL")) {
            return "";
        }
        if (CURRENT_TIMESTAMP.matcher(value).matches()) {
            return " DEFAULT " + currentTimestamp(value);
        }
        if (column.isBooleanType()) {
            return " DEFAULT " + booleanLiteral(parseBooleanLike(value));
        }
        if (column.isNumeric()) {
            if (NUMERIC.matcher(value).matches()) {
                return " DEFAULT " + value;
            }
            if (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")) {
                return " DEFAULT " + booleanLiteral(Boolean.parseBoolean(value));
            }
        }
        if (column.type().startsWith("bit")) {
            return " DEFAULT " + bitDefaultLiteral(value, column);
        }
        if (isExpressionDefault(column, value)) {
            return " DEFAULT (" + value + ")";
        }
        return " DEFAULT " + stringLiteral(value, column);
    }

    protected String currentTimestamp(String raw) {
        return "CURRENT_TIMESTAMP";
    }

    private static boolean isExpressionDefault(ColumnMeta column, String value) {
        if (column.extra != null && column.extra.toUpperCase(Locale.ROOT).contains("DEFAULT_GENERATED")) {
            return true;
        }
        return value.startsWith("(") && value.endsWith(")") && !NUMERIC.matcher(value).matches();
    }

    protected String bitDefaultLiteral(String raw, ColumnMeta column) {
        return bitDefault(raw);
    }

    protected long bitValue(String raw) {
        String v = raw.trim();
        if (v.toLowerCase(Locale.ROOT).startsWith("b'") && v.endsWith("'")) {
            String bits = v.substring(2, v.length() - 1);
            try {
                return Long.parseLong(bits, 2);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        if (v.startsWith("0x") || v.startsWith("0X")) {
            try {
                return Long.parseLong(v.substring(2), 16);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return NUMERIC.matcher(v).matches() ? Long.parseLong(v) : 0;
    }

    private String bitDefault(String raw) {
        return Long.toString(bitValue(raw));
    }

    static boolean parseBooleanLike(String raw) {
        String v = raw == null ? "" : raw.trim();
        if (v.equalsIgnoreCase("true")) {
            return true;
        }
        if (v.equalsIgnoreCase("false")) {
            return false;
        }
        if (v.startsWith("b'") && v.endsWith("'")) {
            return v.substring(2, v.length() - 1).chars().anyMatch(ch -> ch == '1');
        }
        if (v.startsWith("'") && v.endsWith("'") && v.length() >= 2) {
            v = v.substring(1, v.length() - 1);
        }
        try {
            return Double.parseDouble(v) != 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ DML

    @Override
    public String insertPrefix(String qualifiedName, List<String> columns, TableMeta table, boolean upsert) {
        StringBuilder sb = new StringBuilder("INSERT INTO ").append(qualifiedName);
        if (!columns.isEmpty()) {
            sb.append(" (").append(joinQuoted(columns)).append(')');
        }
        return sb.append(" VALUES ").toString();
    }

    @Override
    public String insertSuffix(TableMeta table, List<String> columns, boolean upsert) {
        return "";
    }

    // -------------------------------------------------------------- literals

    @Override
    public String literal(Object value, ColumnMeta column) {
        if (value == null) {
            return "NULL";
        }
        if (column != null && column.isBooleanType()) {
            if (value instanceof Number n) {
                return booleanLiteral(n.intValue() != 0);
            }
            if (value instanceof Boolean b) {
                return booleanLiteral(b);
            }
            if (value instanceof byte[] bytes) {
                return booleanLiteral(firstNonZero(bytes));
            }
            if (value instanceof String s) {
                return booleanLiteral(parseBooleanLike(s));
            }
        }
        if (value instanceof Boolean b) {
            return booleanLiteral(b);
        }
        if (value instanceof BigDecimal decimal) {
            return decimalLiteral(decimal);
        }
        if (value instanceof BigInteger integer) {
            return integer.toString();
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return value.toString();
        }
        if (value instanceof Float f) {
            return floatLiteral(f.doubleValue());
        }
        if (value instanceof Double d) {
            return floatLiteral(d);
        }
        if (value instanceof byte[] bytes) {
            if (column != null && column.type().startsWith("bit")) {
                return bitLiteral(bytes, bitLength(column));
            }
            return binaryLiteral(bytes);
        }
        if (value instanceof LocalDate date) {
            return dateLiteral(date);
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTimeLiteral(dateTime);
        }
        if (value instanceof LocalTime time) {
            return timeLiteral(time.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")));
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return dateTimeLiteral(timestamp.toLocalDateTime());
        }
        if (value instanceof java.sql.Date date) {
            return dateLiteral(date.toLocalDate());
        }
        return stringLiteral(String.valueOf(value), column);
    }

    private static boolean firstNonZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return true;
            }
        }
        return false;
    }

    static int bitLength(ColumnMeta column) {
        String type = column.columnType == null ? "" : column.columnType;
        int open = type.indexOf('(');
        int close = type.indexOf(')');
        if (open > 0 && close > open) {
            try {
                return Integer.parseInt(type.substring(open + 1, close).trim());
            } catch (NumberFormatException ignored) {
                return Math.max(1, type.length());
            }
        }
        return 1;
    }

    @Override
    public String stringLiteral(String value, ColumnMeta column) {
        if (value == null) {
            return "NULL";
        }
        return "'" + value.replace("'", "''") + "'";
    }

    @Override
    public String binaryLiteral(byte[] data) {
        return "X'" + hex(data) + "'";
    }

    @Override
    public String booleanLiteral(boolean value) {
        return value ? "true" : "false";
    }

    @Override
    public String dateLiteral(LocalDate date) {
        return "'" + date + "'";
    }

    @Override
    public String timeLiteral(String time) {
        return "'" + time.replace("'", "''") + "'";
    }

    @Override
    public String dateTimeLiteral(LocalDateTime dateTime) {
        String text = dateTime.getNano() == 0 ? DATE_TIME.format(dateTime) : DATE_TIME_MICROS.format(dateTime);
        return "'" + text + "'";
    }

    @Override
    public String bitLiteral(byte[] bytes, int bits) {
        return binaryLiteral(bytes);
    }

    @Override
    public String decimalLiteral(BigDecimal value) {
        return value.toPlainString();
    }

    protected String floatLiteral(double value) {
        if (!Double.isFinite(value)) {
            return "NULL";
        }
        return Double.toString(value);
    }

    // --------------------------------------------------------------- helpers

    protected String joinQuoted(List<String> identifiers) {
        List<String> quoted = new ArrayList<>(identifiers.size());
        for (String identifier : identifiers) {
            quoted.add(quote(identifier));
        }
        return String.join(", ", quoted);
    }

    protected static String hex(byte[] data) {
        char[] digits = "0123456789ABCDEF".toCharArray();
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            int v = data[i] & 0xFF;
            out[i * 2] = digits[v >>> 4];
            out[i * 2 + 1] = digits[v & 0x0F];
        }
        return new String(out);
    }

    /** Escapes a string for a single-quoted SQL literal using the standard '' doubling. */
    protected static String escapeQuotes(String value) {
        return value.replace("'", "''");
    }

    /** Truncates an identifier to the dialect limit. */
    protected static String fit(String name, int maxLength) {
        return name.length() <= maxLength ? name : name.substring(0, maxLength);
    }
}
