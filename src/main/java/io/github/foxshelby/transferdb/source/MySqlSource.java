package io.github.foxshelby.transferdb.source;

import io.github.foxshelby.transferdb.config.SourceConfig;
import io.github.foxshelby.transferdb.config.TableRequest;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.ForeignKeyMeta;
import io.github.foxshelby.transferdb.meta.IndexMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads schema metadata and streams rows from a MySQL server. */
public final class MySqlSource implements AutoCloseable {

    private final SourceConfig config;
    private Connection metadataConnection;

    public MySqlSource(SourceConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("source 不能为空");
        }
        this.config = config;
    }

    public SourceConfig config() {
        return config;
    }

    public String database() {
        return config.database;
    }

    public Connection connection() throws SQLException {
        if (metadataConnection == null || metadataConnection.isClosed()) {
            metadataConnection = open();
        }
        return metadataConnection;
    }

    public Connection open() throws SQLException {
        Connection connection = DriverManager.getConnection(config.jdbcUrl(), config.user, config.password);
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET SESSION net_write_timeout = 600");
            statement.execute("SET SESSION net_read_timeout = 600");
        } catch (SQLException ignored) {
            // Older servers / restricted accounts may not allow these session variables.
        }
        return connection;
    }

    public String serverVersion() throws SQLException {
        try (Statement statement = connection().createStatement();
             ResultSet rs = statement.executeQuery("SELECT VERSION()")) {
            rs.next();
            return rs.getString(1);
        }
    }

    public void ping() throws SQLException {
        try (Statement statement = connection().createStatement();
             ResultSet rs = statement.executeQuery("SELECT 1")) {
            rs.next();
        }
    }

    public List<String> listDatabases() throws SQLException {
        List<String> databases = new ArrayList<>();
        String sql = "SELECT SCHEMA_NAME FROM information_schema.SCHEMATA "
                + "WHERE SCHEMA_NAME NOT IN ('information_schema','mysql','performance_schema','sys') "
                + "ORDER BY SCHEMA_NAME";
        try (PreparedStatement statement = connection().prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                databases.add(rs.getString(1));
            }
        }
        return databases;
    }

    public List<String> listTables(String schema) throws SQLException {
        List<String> tables = new ArrayList<>();
        String sql = "SELECT TABLE_NAME FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE' ORDER BY TABLE_NAME";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setString(1, schema);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    tables.add(rs.getString(1));
                }
            }
        }
        return tables;
    }

    public List<TableMeta> loadAllTables(String schema) throws SQLException {
        List<TableMeta> tables = new ArrayList<>();
        for (String name : listTables(schema)) {
            tables.add(loadTable(schema, name));
        }
        return tables;
    }

    public TableMeta loadTable(String schema, String table) throws SQLException {
        TableMeta meta = new TableMeta();
        meta.name = table;
        String sql = "SELECT ENGINE, TABLE_COMMENT, TABLE_ROWS FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND TABLE_TYPE = 'BASE TABLE'";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("表不存在或不是基础表: " + schema + "." + table);
                }
                meta.engine = rs.getString("ENGINE");
                meta.comment = rs.getString("TABLE_COMMENT");
                meta.estimatedRows = rs.getLong("TABLE_ROWS");
            }
        }
        meta.columns.addAll(loadColumns(schema, table));
        for (ColumnMeta column : meta.columns) {
            if (column.isAutoIncrement()) {
                meta.hasAutoIncrement = true;
            }
            if ("PRI".equals(column.columnKey)) {
                // Primary key order comes from STATISTICS below; this list is only a fallback.
            }
        }
        meta.primaryKey.addAll(loadPrimaryKey(schema, table));
        if (meta.primaryKey.isEmpty()) {
            for (ColumnMeta column : meta.columns) {
                if ("PRI".equals(column.columnKey)) {
                    meta.primaryKey.add(column.name);
                }
            }
        }
        meta.indexes.addAll(loadIndexes(schema, table));
        meta.foreignKeys.addAll(loadForeignKeys(schema, table));
        return meta;
    }

    private List<ColumnMeta> loadColumns(String schema, String table) throws SQLException {
        List<ColumnMeta> columns = new ArrayList<>();
        String sql = "SELECT COLUMN_NAME, DATA_TYPE, COLUMN_TYPE, CHARACTER_MAXIMUM_LENGTH, "
                + "CHARACTER_OCTET_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE, DATETIME_PRECISION, "
                + "IS_NULLABLE, COLUMN_DEFAULT, EXTRA, GENERATION_EXPRESSION, COLUMN_COMMENT, COLUMN_KEY "
                + "FROM information_schema.COLUMNS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    ColumnMeta column = new ColumnMeta();
                    column.name = rs.getString("COLUMN_NAME");
                    column.dataType = rs.getString("DATA_TYPE");
                    column.columnType = rs.getString("COLUMN_TYPE");
                    String type = column.type();
                    boolean binaryType = type.equals("binary") || type.equals("varbinary")
                            || type.equals("tinyblob") || type.equals("blob")
                            || type.equals("mediumblob") || type.equals("longblob");
                    long maxLength = rs.getLong(binaryType ? "CHARACTER_OCTET_LENGTH" : "CHARACTER_MAXIMUM_LENGTH");
                    column.charLength = rs.wasNull() ? 0 : maxLength;
                    column.precision = rs.getInt("NUMERIC_PRECISION");
                    column.scale = rs.getInt("NUMERIC_SCALE");
                    column.datetimePrecision = rs.getInt("DATETIME_PRECISION");
                    column.nullable = !"NO".equalsIgnoreCase(rs.getString("IS_NULLABLE"));
                    column.defaultValue = rs.getString("COLUMN_DEFAULT");
                    column.extra = rs.getString("EXTRA");
                    column.autoIncrement = column.extra != null
                            && column.extra.toLowerCase(Locale.ROOT).contains("auto_increment");
                    column.generationExpression = rs.getString("GENERATION_EXPRESSION");
                    column.comment = rs.getString("COLUMN_COMMENT");
                    column.columnKey = rs.getString("COLUMN_KEY");
                    columns.add(column);
                }
            }
        }
        return columns;
    }

    private List<String> loadPrimaryKey(String schema, String table) throws SQLException {
        List<String> columns = new ArrayList<>();
        String sql = "SELECT COLUMN_NAME FROM information_schema.STATISTICS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND INDEX_NAME = 'PRIMARY' "
                + "ORDER BY SEQ_IN_INDEX";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString(1));
                }
            }
        }
        return columns;
    }

    private List<IndexMeta> loadIndexes(String schema, String table) throws SQLException {
        Map<String, IndexMeta> indexes = new LinkedHashMap<>();
        String sql = "SELECT INDEX_NAME, NON_UNIQUE, INDEX_TYPE, SEQ_IN_INDEX, COLUMN_NAME, SUB_PART "
                + "FROM information_schema.STATISTICS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND INDEX_NAME <> 'PRIMARY' "
                + "ORDER BY INDEX_NAME, SEQ_IN_INDEX";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("INDEX_NAME");
                    IndexMeta index = indexes.computeIfAbsent(name, key -> {
                        IndexMeta created = new IndexMeta();
                        created.name = key;
                        try {
                            created.unique = rs.getInt("NON_UNIQUE") == 0;
                            created.type = rs.getString("INDEX_TYPE");
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                        return created;
                    });
                    int prefix = rs.getInt("SUB_PART");
                    Integer prefixLength = rs.wasNull() ? null : prefix;
                    index.columns.add(new IndexMeta.IndexColumn(rs.getString("COLUMN_NAME"), prefixLength));
                }
            }
        }
        return new ArrayList<>(indexes.values());
    }

    private List<ForeignKeyMeta> loadForeignKeys(String schema, String table) throws SQLException {
        Map<String, ForeignKeyMeta> foreignKeys = new LinkedHashMap<>();
        String sql = "SELECT k.CONSTRAINT_NAME, k.COLUMN_NAME, k.REFERENCED_TABLE_SCHEMA, "
                + "k.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, r.UPDATE_RULE, r.DELETE_RULE "
                + "FROM information_schema.KEY_COLUMN_USAGE k "
                + "JOIN information_schema.REFERENTIAL_CONSTRAINTS r "
                + "ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME "
                + "AND r.TABLE_NAME = k.TABLE_NAME "
                + "WHERE k.TABLE_SCHEMA = ? AND k.TABLE_NAME = ? AND k.REFERENCED_TABLE_NAME IS NOT NULL "
                + "ORDER BY k.CONSTRAINT_NAME, k.ORDINAL_POSITION";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("CONSTRAINT_NAME");
                    ForeignKeyMeta foreignKey = foreignKeys.computeIfAbsent(name, key -> {
                        ForeignKeyMeta created = new ForeignKeyMeta();
                        created.name = key;
                        try {
                            created.referencedTable = rs.getString("REFERENCED_TABLE_NAME");
                            created.onUpdate = rs.getString("UPDATE_RULE");
                            created.onDelete = rs.getString("DELETE_RULE");
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                        return created;
                    });
                    foreignKey.columns.add(rs.getString("COLUMN_NAME"));
                    foreignKey.referencedColumns.add(rs.getString("REFERENCED_COLUMN_NAME"));
                }
            }
        }
        return new ArrayList<>(foreignKeys.values());
    }

    /** Opens a dedicated streaming connection; the returned iterator owns and closes it. */
    public RowIterator openRows(TableMeta table, String schema, TableRequest request) throws SQLException {
        Connection connection = open();
        List<ColumnMeta> columns = selectColumns(table, request);
        StringBuilder sql = new StringBuilder("SELECT ");
        if (columns.isEmpty()) {
            sql.append('*');
        } else {
            for (int i = 0; i < columns.size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                sql.append('`').append(columns.get(i).name.replace("`", "``")).append('`');
            }
        }
        sql.append(" FROM `").append(schema.replace("`", "``")).append("`.`")
                .append(table.name.replace("`", "``")).append('`');
        if (request != null && request.hasWhere()) {
            sql.append(" WHERE ").append(request.where);
        }
        if (request != null && request.orderBy != null && !request.orderBy.isBlank()) {
            sql.append(" ORDER BY ").append(request.orderBy);
        }
        long offset = request == null || request.offset == null ? 0 : request.offset;
        if (request != null && request.limit != null) {
            sql.append(" LIMIT ").append(request.limit);
            if (offset > 0) {
                sql.append(" OFFSET ").append(offset);
            }
        } else if (offset > 0) {
            sql.append(" LIMIT 18446744073709551615 OFFSET ").append(offset);
        }

        try {
            Statement statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            statement.setFetchSize(Integer.MIN_VALUE);
            ResultSet rs = statement.executeQuery(sql.toString());
            return new RowIterator(connection, statement, rs, columns);
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    /**
     * Counts rows matching the table filter (WHERE only); the caller applies LIMIT/OFFSET and
     * per-table row caps to derive the expected exported row count.
     */
    public long countRows(TableMeta table, String schema, TableRequest request) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM `")
                .append(schema.replace("`", "``")).append("`.`")
                .append(table.name.replace("`", "``")).append('`');
        if (request != null && request.hasWhere()) {
            sql.append(" WHERE ").append(request.where);
        }
        try (Statement statement = connection().createStatement();
             ResultSet rs = statement.executeQuery(sql.toString())) {
            rs.next();
            return rs.getLong(1);
        }
    }

    public List<ColumnMeta> selectColumns(TableMeta table, TableRequest request) {
        if (request == null || request.columns == null || request.columns.isEmpty()) {
            List<ColumnMeta> columns = new ArrayList<>();
            for (ColumnMeta column : table.columns) {
                if (!column.isGenerated()) {
                    columns.add(column);
                }
            }
            return columns;
        }
        List<ColumnMeta> selected = new ArrayList<>();
        for (String name : request.columns) {
            ColumnMeta column = table.column(name);
            if (column == null) {
                for (ColumnMeta candidate : table.columns) {
                    if (candidate.name.equalsIgnoreCase(name)) {
                        column = candidate;
                        break;
                    }
                }
            }
            if (column == null) {
                throw new IllegalArgumentException("表 " + table.name + " 中不存在列: " + name);
            }
            selected.add(column);
        }
        return selected;
    }

    @Override
    public void close() {
        if (metadataConnection != null) {
            try {
                metadataConnection.close();
            } catch (SQLException ignored) {
                // ignore
            }
            metadataConnection = null;
        }
    }
}
