package io.github.foxshelby.transferdb.dialect;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.config.ExportRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Microsoft SQL Server target. */
public final class SqlServerDialect extends AbstractDialect {

    @Override
    public String id() {
        return "sqlserver";
    }

    @Override
    public String label() {
        return "Microsoft SQL Server";
    }

    @Override
    public String description() {
        return "SQL Server 方言：NVARCHAR/DATETIME2/VARBINARY(MAX)，使用 IDENTITY 与扩展属性注释。";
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
    public String dropTable(String qualifiedName, boolean ifExists) {
        // SQL Server 2016+ supports DROP TABLE IF EXISTS, independent of CREATE TABLE IF NOT EXISTS.
        return "DROP TABLE IF EXISTS " + qualifiedName + ";";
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
        StringBuilder sb = new StringBuilder("MERGE INTO ").append(qualifiedName)
                .append(" AS t USING (").append(select).append(") AS s ON (");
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
    public boolean supportsIdentityInsert() {
        return true;
    }

    @Override
    public String defaultSchema() {
        return "dbo";
    }

    @Override
    public String quote(String identifier) {
        return "[" + identifier.replace("]", "]]") + "]";
    }

    @Override
    public String columnType(ColumnMeta column, DdlOptions options) {
        int charLength = (int) Math.min(1_000_000L, Math.max(1L, column.charLength));
        int precision = Math.max(0, column.precision);
        int scale = Math.max(0, column.scale);
        switch (column.type()) {
            case "tinyint":
                return "smallint";
            case "smallint":
                return column.isUnsigned() ? "int" : "smallint";
            case "mediumint":
                return "int";
            case "int":
            case "integer":
                return column.isUnsigned() ? "bigint" : "int";
            case "bigint":
                // SQL Server has no unsigned integers. numeric(20) would hold the full range but breaks
                // foreign keys and joins against bigint identity columns, so keep bigint and let values
                // beyond 2^63-1 fail loudly instead of corrupting relationships.
                return "bigint";
            case "decimal":
            case "numeric":
                return "decimal(" + Math.min(38, Math.max(1, precision)) + "," + Math.min(scale, 38) + ")";
            case "float":
                return "real";
            case "double":
            case "real":
                return "float";
            case "bit": {
                int bits = Math.max(1, precision);
                return bits == 1 ? "bit" : "varbinary(" + Math.max(1, (bits + 7) / 8) + ")";
            }
            case "char":
            case "varchar":
                return charLength > 4000 ? "nvarchar(max)" : "nvarchar(" + charLength + ")";
            case "tinytext":
            case "text":
            case "mediumtext":
            case "longtext":
            case "json":
                return "nvarchar(max)";
            case "enum":
            case "set":
                return charLength > 4000 ? "nvarchar(max)" : "nvarchar(" + charLength + ")";
            case "binary":
            case "varbinary":
                return charLength > 8000 ? "varbinary(max)" : "varbinary(" + charLength + ")";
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
                return options.geometryAsText ? "nvarchar(max)" : "varbinary(max)";
            case "date":
                return "date";
            case "datetime":
            case "timestamp": {
                int p = Math.min(7, Math.max(0, column.datetimePrecision));
                return "datetime2(" + (p > 0 ? p : 7) + ")";
            }
            case "time": {
                int p = Math.min(7, Math.max(0, column.datetimePrecision));
                return "time(" + p + ")";
            }
            case "year":
                return "smallint";
            default:
                return "nvarchar(max)";
        }
    }

    @Override
    protected String identityClause(ColumnMeta column) {
        return "IDENTITY(1,1)";
    }

    @Override
    public String createSchema(String schema) {
        return "IF SCHEMA_ID(" + stringLiteral(schema, null) + ") IS NULL EXEC("
                + stringLiteral("CREATE SCHEMA " + quote(schema), null) + ");";
    }

    @Override
    public boolean supportsTransaction() {
        return true;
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
    public String identityInsertOn(String qualifiedName) {
        return "SET IDENTITY_INSERT " + qualifiedName + " ON;";
    }

    @Override
    public String identityInsertOff(String qualifiedName) {
        return "SET IDENTITY_INSERT " + qualifiedName + " OFF;";
    }

    @Override
    public String preamble(ExportRequest request) {
        return "SET NOCOUNT ON;\nSET XACT_ABORT ON;\n";
    }

    @Override
    public String disableForeignKeyChecks(String qualifiedTable) {
        return "ALTER TABLE " + qualifiedTable + " NOCHECK CONSTRAINT ALL;";
    }

    @Override
    public String enableForeignKeyChecks(String qualifiedTable) {
        return "ALTER TABLE " + qualifiedTable + " WITH CHECK CHECK CONSTRAINT ALL;";
    }

    @Override
    public List<String> comments(TableMeta table, String schema) {
        List<String> statements = new ArrayList<>();
        if (table.comment != null && !table.comment.isEmpty()) {
            statements.addAll(commentStatements(schema, table.name, null, table.comment));
        }
        for (ColumnMeta column : table.columns) {
            if (column.comment != null && !column.comment.isEmpty()) {
                statements.addAll(commentStatements(schema, table.name, column, column.comment));
            }
        }
        return statements;
    }

    private List<String> commentStatements(String schema, String table, ColumnMeta column, String comment) {
        String schemaName = schema == null || schema.isEmpty() ? defaultSchema() : schema;
        String objectName = schemaName + "." + table;
        String escapedObject = objectName.replace("'", "''");
        String minorId = column == null ? "0"
                : "COLUMNPROPERTY(OBJECT_ID(N'" + escapedObject + "'), N'"
                + column.name.replace("'", "''") + "', 'ColumnId')";
        String params = "N'SCHEMA', N'" + schemaName.replace("'", "''") + "', N'TABLE', N'"
                + table.replace("'", "''") + "'";
        if (column != null) {
            params += ", N'COLUMN', N'" + column.name.replace("'", "''") + "'";
        }
        String value = stringLiteral(comment, column);
        String condition = "IF EXISTS (SELECT 1 FROM sys.extended_properties WHERE major_id = OBJECT_ID(N'"
                + escapedObject + "') AND minor_id = " + minorId + " AND name = N'MS_Description')";
        String missing = "IF NOT EXISTS (SELECT 1 FROM sys.extended_properties WHERE major_id = OBJECT_ID(N'"
                + escapedObject + "') AND minor_id = " + minorId + " AND name = N'MS_Description')";
        // Two standalone statements instead of IF/ELSE so script splitters and sqlcmd both run them.
        return List.of(
                condition + " EXEC sp_updateextendedproperty N'MS_Description', " + value + ", " + params + ";",
                missing + " EXEC sp_addextendedproperty N'MS_Description', " + value + ", " + params + ";");
    }

    @Override
    public String stringLiteral(String value, ColumnMeta column) {
        if (value == null) {
            return "NULL";
        }
        if (value.length() <= 2000) {
            return "N'" + escapeQuotes(value) + "'";
        }
        List<String> parts = new ArrayList<>();
        for (int offset = 0; offset < value.length(); offset += 2000) {
            String chunk = value.substring(offset, Math.min(value.length(), offset + 2000));
            parts.add(offset == 0
                    ? "CAST(N'" + escapeQuotes(chunk) + "' AS NVARCHAR(MAX))"
                    : "N'" + escapeQuotes(chunk) + "'");
        }
        return String.join(" + ", parts);
    }

    @Override
    public String binaryLiteral(byte[] data) {
        if (data == null || data.length == 0) {
            return "0x";
        }
        if (data.length <= 4000) {
            return "0x" + hex(data);
        }
        List<String> parts = new ArrayList<>();
        for (int offset = 0; offset < data.length; offset += 4000) {
            byte[] chunk = Arrays.copyOfRange(data, offset, Math.min(data.length, offset + 4000));
            parts.add(offset == 0
                    ? "CAST(0x" + hex(chunk) + " AS VARBINARY(MAX))"
                    : "0x" + hex(chunk));
        }
        return String.join(" + ", parts);
    }

    @Override
    protected String bitDefaultLiteral(String raw, ColumnMeta column) {
        long value = bitValue(raw);
        int bytes = Math.max(1, (bitLength(column) + 7) / 8);
        String hex = Long.toHexString(value);
        if (hex.length() > bytes * 2) {
            hex = hex.substring(hex.length() - bytes * 2);
        }
        return "0x" + "0".repeat(Math.max(0, bytes * 2 - hex.length())) + hex.toUpperCase(Locale.ROOT);
    }

    @Override
    public String bitLiteral(byte[] bytes, int bits) {
        return "0x" + hex(bytes);
    }

    @Override
    public String booleanLiteral(boolean value) {
        return value ? "1" : "0";
    }

    @Override
    public String dateTimeLiteral(LocalDateTime dateTime) {
        String base = String.format("%04d-%02d-%02dT%02d:%02d:%02d",
                dateTime.getYear(), dateTime.getMonthValue(), dateTime.getDayOfMonth(),
                dateTime.getHour(), dateTime.getMinute(), dateTime.getSecond());
        int nanos = dateTime.getNano();
        if (nanos == 0) {
            return "'" + base + "'";
        }
        long fraction = nanos / 100L;
        return "'" + base + String.format(".%07d", fraction) + "'";
    }
}
