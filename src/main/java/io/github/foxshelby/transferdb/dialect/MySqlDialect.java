package io.github.foxshelby.transferdb.dialect;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.util.List;

/**
 * MySQL / MariaDB target. Keeps the original MySQL type text, which gives the best fidelity
 * for enum/set/unsigned/zerofill columns.
 */
public final class MySqlDialect extends AbstractDialect {

    @Override
    public String id() {
        return "mysql";
    }

    @Override
    public String label() {
        return "MySQL / MariaDB";
    }

    @Override
    public String description() {
        return "保留原始 MySQL 类型（enum/set/unsigned 等），使用反引号标识符与 AUTO_INCREMENT。";
    }

    @Override
    public int maxIdentifierLength() {
        return 64;
    }

    @Override
    public boolean supportsMultiRowInsert() {
        return true;
    }

    @Override
    public boolean supportsIfNotExists() {
        return true;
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
    public boolean supportsUpsert() {
        return true;
    }

    @Override
    public boolean foreignKeysInline() {
        return false;
    }

    @Override
    public String quote(String identifier) {
        return "`" + identifier.replace("`", "``") + "`";
    }

    @Override
    public String columnType(ColumnMeta column, DdlOptions options) {
        if (column.isGeometry() && options.geometryAsText) {
            // WKT 文本落进 MySQL 时不能再声明成 geometry 类型
            return "longtext";
        }
        String type = column.columnType;
        if (type == null || type.isBlank()) {
            type = column.dataType;
        }
        return type;
    }

    @Override
    protected String identityClause(ColumnMeta column) {
        return "AUTO_INCREMENT";
    }

    @Override
    protected String extraColumnClause(ColumnMeta column) {
        String extra = column.extra == null ? "" : column.extra;
        if (extra.toLowerCase().contains("on update current_timestamp")) {
            return "ON UPDATE CURRENT_TIMESTAMP";
        }
        return "";
    }

    @Override
    protected String inlineColumnComment(ColumnMeta column) {
        if (column.comment == null || column.comment.isEmpty()) {
            return "";
        }
        return "COMMENT " + stringLiteral(column.comment, column);
    }

    @Override
    protected String tableSuffix(TableMeta table, DdlOptions options) {
        StringBuilder sb = new StringBuilder(" ENGINE=");
        sb.append(table.engine == null || table.engine.isBlank() ? "InnoDB" : table.engine);
        sb.append(" DEFAULT CHARSET=utf8mb4");
        if (options.includeComments && table.comment != null && !table.comment.isEmpty()) {
            sb.append(" COMMENT=").append(stringLiteral(table.comment, null));
        }
        return sb.toString();
    }

    @Override
    public String createSchema(String schema) {
        return "CREATE DATABASE IF NOT EXISTS " + quote(schema) + ";";
    }

    @Override
    protected String currentTimestamp(String raw) {
        return raw.toUpperCase().replace("NOW()", "CURRENT_TIMESTAMP");
    }

    @Override
    protected boolean supportsFullText() {
        return true;
    }

    @Override
    protected boolean supportsIndexPrefix() {
        return true;
    }

    @Override
    protected boolean supportsOnUpdate() {
        return true;
    }

    @Override
    public String stringLiteral(String value, ColumnMeta column) {
        if (value == null) {
            return "NULL";
        }
        StringBuilder sb = new StringBuilder(value.length() + 8);
        sb.append('\'');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '\'' -> sb.append("''");
                case '\\' -> sb.append("\\\\");
                case '\0' -> sb.append("\\0");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\u001A' -> sb.append("\\Z");
                default -> sb.append(ch);
            }
        }
        sb.append('\'');
        return sb.toString();
    }

    @Override
    public String binaryLiteral(byte[] data) {
        return "X'" + hex(data) + "'";
    }

    @Override
    public String bitLiteral(byte[] bytes, int bits) {
        long value = 0;
        for (byte b : bytes) {
            value = (value << 8) | (b & 0xFF);
        }
        String binary = Long.toBinaryString(value);
        if (binary.length() > bits) {
            binary = binary.substring(binary.length() - bits);
        }
        binary = "0".repeat(Math.max(0, bits - binary.length())) + binary;
        return "b'" + binary + "'";
    }

    @Override
    public String booleanLiteral(boolean value) {
        return value ? "1" : "0";
    }

    @Override
    public String insertSuffix(TableMeta table, List<String> columns, boolean upsert) {
        if (!upsert || table.primaryKey.isEmpty() || columns.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" ON DUPLICATE KEY UPDATE ");
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quote(columns.get(i))).append("=VALUES(").append(quote(columns.get(i))).append(')');
        }
        return sb.toString();
    }

    @Override
    public String preamble(ExportRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append("/*!40101 SET NAMES utf8mb4 */;\n");
        sb.append("SET SQL_MODE='NO_AUTO_VALUE_ON_ZERO';\n");
        sb.append("SET UNIQUE_CHECKS=0;\n");
        if (request.data.disableForeignKeys) {
            sb.append("SET FOREIGN_KEY_CHECKS=0;\n");
        }
        return sb.toString();
    }

    @Override
    public String postamble(ExportRequest request) {
        if (request.data.disableForeignKeys) {
            return "SET FOREIGN_KEY_CHECKS=1;\n";
        }
        return "";
    }

    @Override
    public String beginTransaction() {
        return "START TRANSACTION;";
    }
}
