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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reads schema metadata and streams rows from a MySQL server. */
public final class MySqlSource implements AutoCloseable {

    /** Table names per {@code IN (...)} batch; 500 keeps the statement well under max_allowed_packet. */
    private static final int NAME_CHUNK = 500;

    private final SourceConfig config;
    private Connection metadataConnection;
    /** Reused by every {@link #openRows} call: a fresh connection per table is pure latency. */
    private Connection streamingConnection;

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
        return new ArrayList<>(loadTables(schema, listTables(schema)).values());
    }

    /**
     * Loads metadata for many tables at once: four {@code information_schema} queries per chunk of
     * table names instead of five queries per table. Round trips dominate on a remote server, so a
     * 1900-table schema drops from ~9500 queries to a few dozen.
     */
    public Map<String, TableMeta> loadTables(String schema, List<String> names) throws SQLException {
        Map<String, TableMeta> metas = new LinkedHashMap<>();
        if (names == null || names.isEmpty()) {
            return metas;
        }
        List<String> unique = new ArrayList<>(new LinkedHashSet<>(names));
        for (int from = 0; from < unique.size(); from += NAME_CHUNK) {
            List<String> chunk = unique.subList(from, Math.min(unique.size(), from + NAME_CHUNK));
            String in = placeholders(chunk.size());
            loadBaseRows(schema, chunk, in, metas);
            loadColumnRows(schema, chunk, in, metas);
            loadIndexRows(schema, chunk, in, metas);
            loadForeignKeyRows(schema, chunk, in, metas);
        }
        for (TableMeta meta : metas.values()) {
            for (ColumnMeta column : meta.columns) {
                if (column.isAutoIncrement()) {
                    meta.hasAutoIncrement = true;
                }
            }
            if (meta.primaryKey.isEmpty()) {
                // STATISTICS can be unavailable on restricted accounts; COLUMN_KEY is the fallback.
                for (ColumnMeta column : meta.columns) {
                    if ("PRI".equals(column.columnKey)) {
                        meta.primaryKey.add(column.name);
                    }
                }
            }
        }
        return metas;
    }

    public TableMeta loadTable(String schema, String table) throws SQLException {
        TableMeta meta = loadTables(schema, List.of(table)).get(table);
        if (meta == null) {
            throw new IllegalArgumentException("表不存在或不是基础表: " + schema + "." + table);
        }
        return meta;
    }

    private static String placeholders(int count) {
        StringBuilder sql = new StringBuilder(count * 2);
        for (int i = 0; i < count; i++) {
            sql.append(i == 0 ? "?" : ",?");
        }
        return sql.toString();
    }

    private static void bindNames(PreparedStatement statement, String schema, List<String> names)
            throws SQLException {
        statement.setString(1, schema);
        for (int i = 0; i < names.size(); i++) {
            statement.setString(2 + i, names.get(i));
        }
    }

    private void loadBaseRows(String schema, List<String> names, String in, Map<String, TableMeta> metas)
            throws SQLException {
        String sql = "SELECT TABLE_NAME, ENGINE, TABLE_COMMENT, TABLE_ROWS FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME IN (" + in + ")";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            bindNames(statement, schema, names);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    TableMeta meta = new TableMeta();
                    meta.name = rs.getString("TABLE_NAME");
                    meta.engine = rs.getString("ENGINE");
                    meta.comment = rs.getString("TABLE_COMMENT");
                    meta.estimatedRows = rs.getLong("TABLE_ROWS");
                    metas.put(meta.name, meta);
                }
            }
        }
    }

    private void loadColumnRows(String schema, List<String> names, String in, Map<String, TableMeta> metas)
            throws SQLException {
        String sql = "SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, COLUMN_TYPE, CHARACTER_MAXIMUM_LENGTH, "
                + "CHARACTER_OCTET_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE, DATETIME_PRECISION, "
                + "IS_NULLABLE, COLUMN_DEFAULT, EXTRA, GENERATION_EXPRESSION, COLUMN_COMMENT, COLUMN_KEY "
                + "FROM information_schema.COLUMNS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME IN (" + in + ") "
                + "ORDER BY TABLE_NAME, ORDINAL_POSITION";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            bindNames(statement, schema, names);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    TableMeta meta = metas.get(rs.getString("TABLE_NAME"));
                    if (meta != null) {
                        meta.columns.add(readColumn(rs));
                    }
                }
            }
        }
    }

    private static ColumnMeta readColumn(ResultSet rs) throws SQLException {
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
        return column;
    }

    private void loadIndexRows(String schema, List<String> names, String in, Map<String, TableMeta> metas)
            throws SQLException {
        String sql = "SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, INDEX_TYPE, SEQ_IN_INDEX, COLUMN_NAME, SUB_PART "
                + "FROM information_schema.STATISTICS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME IN (" + in + ") "
                + "ORDER BY TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            bindNames(statement, schema, names);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    TableMeta meta = metas.get(rs.getString("TABLE_NAME"));
                    if (meta == null) {
                        continue;
                    }
                    String indexName = rs.getString("INDEX_NAME");
                    if ("PRIMARY".equals(indexName)) {
                        // Primary key order comes from SEQ_IN_INDEX, which the ORDER BY above keeps.
                        meta.primaryKey.add(rs.getString("COLUMN_NAME"));
                        continue;
                    }
                    IndexMeta index = findOrCreateIndex(meta.indexes, indexName, rs);
                    int prefix = rs.getInt("SUB_PART");
                    Integer prefixLength = rs.wasNull() ? null : prefix;
                    index.columns.add(new IndexMeta.IndexColumn(rs.getString("COLUMN_NAME"), prefixLength));
                }
            }
        }
    }

    private static IndexMeta findOrCreateIndex(List<IndexMeta> indexes, String name, ResultSet rs)
            throws SQLException {
        for (IndexMeta index : indexes) {
            if (index.name.equals(name)) {
                return index;
            }
        }
        IndexMeta created = new IndexMeta();
        created.name = name;
        created.unique = rs.getInt("NON_UNIQUE") == 0;
        created.type = rs.getString("INDEX_TYPE");
        indexes.add(created);
        return created;
    }

    private void loadForeignKeyRows(String schema, List<String> names, String in, Map<String, TableMeta> metas)
            throws SQLException {
        String sql = "SELECT k.TABLE_NAME, k.CONSTRAINT_NAME, k.COLUMN_NAME, k.REFERENCED_TABLE_SCHEMA, "
                + "k.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, r.UPDATE_RULE, r.DELETE_RULE "
                + "FROM information_schema.KEY_COLUMN_USAGE k "
                + "JOIN information_schema.REFERENTIAL_CONSTRAINTS r "
                + "ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME "
                + "AND r.TABLE_NAME = k.TABLE_NAME "
                + "WHERE k.TABLE_SCHEMA = ? AND k.TABLE_NAME IN (" + in + ") "
                + "AND k.REFERENCED_TABLE_NAME IS NOT NULL "
                + "ORDER BY k.TABLE_NAME, k.CONSTRAINT_NAME, k.ORDINAL_POSITION";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            bindNames(statement, schema, names);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    TableMeta meta = metas.get(rs.getString("TABLE_NAME"));
                    if (meta == null) {
                        continue;
                    }
                    ForeignKeyMeta foreignKey = findOrCreateForeignKey(meta.foreignKeys,
                            rs.getString("CONSTRAINT_NAME"), rs);
                    foreignKey.columns.add(rs.getString("COLUMN_NAME"));
                    foreignKey.referencedColumns.add(rs.getString("REFERENCED_COLUMN_NAME"));
                }
            }
        }
    }

    private static ForeignKeyMeta findOrCreateForeignKey(List<ForeignKeyMeta> foreignKeys, String name,
                                                        ResultSet rs) throws SQLException {
        for (ForeignKeyMeta foreignKey : foreignKeys) {
            if (foreignKey.name.equals(name)) {
                return foreignKey;
            }
        }
        ForeignKeyMeta created = new ForeignKeyMeta();
        created.name = name;
        created.referencedTable = rs.getString("REFERENCED_TABLE_NAME");
        created.onUpdate = rs.getString("UPDATE_RULE");
        created.onDelete = rs.getString("DELETE_RULE");
        foreignKeys.add(created);
        return created;
    }

    /** Opens a dedicated streaming connection; the returned iterator owns and closes it. */
    public RowIterator openRows(TableMeta table, String schema, TableRequest request) throws SQLException {
        return openRows(table, schema, request, false);
    }

    /**
     * @param geometryAsText 几何列改用 {@code ST_AsText(...)} 读出 WKT 文本，
     *                       此时返回的列元数据也是文本副本，字面量按字符串生成
     */
    public RowIterator openRows(TableMeta table, String schema, TableRequest request, boolean geometryAsText)
            throws SQLException {
        Connection connection = streaming();
        List<ColumnMeta> selected = selectColumns(table, request);
        List<ColumnMeta> columns = selected;
        if (geometryAsText) {
            columns = new ArrayList<>(selected.size());
            for (ColumnMeta column : selected) {
                columns.add(column.isGeometry() ? column.asTextColumn() : column);
            }
        }
        StringBuilder sql = new StringBuilder("SELECT ");
        if (selected.isEmpty()) {
            sql.append('*');
        } else {
            for (int i = 0; i < selected.size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                ColumnMeta column = selected.get(i);
                String quoted = '`' + column.name.replace("`", "``") + '`';
                if (geometryAsText && column.isGeometry()) {
                    // 由 MySQL 负责 SRID+WKB → WKT，避免在客户端实现几何解析
                    sql.append("ST_AsText(").append(quoted).append(") AS ").append(quoted);
                } else {
                    sql.append(quoted);
                }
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
            if (config.fetchSize > 0) {
                // 服务端游标：每次往返取 fetchSize 行，比逐行流式快一个数量级
                statement.setFetchSize(config.fetchSize);
            } else {
                statement.setFetchSize(Integer.MIN_VALUE);
            }
            ResultSet rs = statement.executeQuery(sql.toString());
            return new RowIterator(connection, statement, rs, columns, false);
        } catch (SQLException e) {
            // A half-broken connection would poison every following table; reopen on next use.
            closeStreaming();
            throw e;
        }
    }

    private Connection streaming() throws SQLException {
        if (streamingConnection == null || streamingConnection.isClosed()) {
            streamingConnection = open();
        }
        return streamingConnection;
    }

    private void closeStreaming() {
        if (streamingConnection != null) {
            try {
                streamingConnection.close();
            } catch (SQLException ignored) {
                // ignore
            }
            streamingConnection = null;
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
        closeStreaming();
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
