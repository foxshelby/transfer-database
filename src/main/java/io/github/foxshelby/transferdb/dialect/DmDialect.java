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
            // DM 的 IDENTITY 列只接受整型，NUMBER(p) 会报 [-2713] Invalid identity column data type；
            // 同时外键两端类型必须一致，所以整型统一映射成 DM 原生整型而不是 NUMBER。
            case "tinyint":
                return "SMALLINT";
            case "smallint":
                return "SMALLINT";
            case "mediumint":
                return "INT";
            case "int":
            case "integer":
                // MySQL INT UNSIGNED 上限 4294967295 超出 DM INT 范围，用 BIGINT 承载
                return column.isUnsigned() ? "BIGINT" : "INT";
            case "bigint":
                // 与 PG/SQL Server 一致：无符号 bigint 也映射为 64 位整型，
                // 超过 2^63-1 的值需要改用 NUMBER(20) 并自行处理外键。
                return "BIGINT";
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
                // DM 的 CHAR(n CHAR) 限定符不生效（实测仍按字节），且 LENGTH_IN_CHAR=0 的实例上
                // VARCHAR(n) 按字节计，中文很容易超长（[-6169] Column ... out of length）。
                // 统一用 VARCHAR(n CHAR) 显式声明按字符计，两种实例都能正确存中文。
                return charLength > 8000 ? "CLOB" : "VARCHAR(" + charLength + " CHAR)";
            case "varchar":
                return charLength > 8000 ? "CLOB" : "VARCHAR(" + charLength + " CHAR)";
            case "tinytext":
            case "text":
            case "mediumtext":
            case "longtext":
            case "json":
                return "CLOB";
            case "enum":
            case "set":
                return "VARCHAR(" + charLength + " CHAR)";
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
                return options.geometryAsText ? "CLOB" : "BLOB";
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

    /**
     * DM 单条 SQL 字面量上限约 65535 字符（HEXTORAW 里一个字节占两个字符），超过会报
     * {@code [-6108] String truncated}。geometry / BLOB 的 WKB 很容易超过这个长度，
     * 所以超限的行改用 PL/SQL + DBMS_LOB.WRITEAPPEND 分块写入。
     */
    private static final int BINARY_CHUNK = 16_000;
    private static final int TEXT_CHUNK = 4_000;

    @Override
    public boolean needsLobRow(List<Object> values, List<ColumnMeta> columns) {
        for (int i = 0; i < values.size(); i++) {
            Object value = values.get(i);
            ColumnMeta column = columns.get(i);
            if (value instanceof byte[] bytes && column.isBinary() && bytes.length > BINARY_CHUNK) {
                return true;
            }
            if (value instanceof String text && text.length() > TEXT_CHUNK) {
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
                    || value instanceof String text && text.length() > TEXT_CHUNK;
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
                for (int offset = 0; offset < text.length(); offset += TEXT_CHUNK) {
                    String chunk = text.substring(offset, Math.min(text.length(), offset + TEXT_CHUNK));
                    // 字面量里的 \r\n 会被 DM 归一成一个换行，WRITEAPPEND 的字符数就对不上
                    // （[-6835] The data in the buffer is not enough）；用 CHR() 拼出来可原样保留。
                    sb.append("  DBMS_LOB.WRITEAPPEND(").append(lob.variable()).append(", ")
                            .append(chunk.length()).append(", ").append(textExpression(chunk)).append(");\n");
                }
            }
        }
        sb.append("END;\n/\n");
        return sb.toString();
    }

    /** 把含换行的文本拼成 DM 表达式：换行处用 CHR(13)/CHR(10) 连接，避免字面量归一化。 */
    private static String textExpression(String text) {
        StringBuilder expression = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\r' || ch == '\n') {
                if (literal.length() > 0) {
                    if (expression.length() > 0) {
                        expression.append("||");
                    }
                    expression.append('\'').append(escapeQuotes(literal.toString())).append('\'');
                    literal.setLength(0);
                }
                if (expression.length() > 0) {
                    expression.append("||");
                }
                expression.append(ch == '\r' ? "CHR(13)" : "CHR(10)");
            } else {
                literal.append(ch);
            }
        }
        if (literal.length() > 0) {
            if (expression.length() > 0) {
                expression.append("||");
            }
            expression.append('\'').append(escapeQuotes(literal.toString())).append('\'');
        }
        return expression.length() == 0 ? "''" : expression.toString();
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
        // 数据里常有 &（HTML 实体、URL 参数），disql 默认把 & 当成替换变量并弹出交互式输入，
        // 导入会卡在 "input xxx value:" 导致后续数据一条都没写进去。
        return "SET DEFINE OFF;";
    }
}
