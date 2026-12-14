package io.github.foxshelby.transferdb.source;

import io.github.foxshelby.transferdb.meta.ColumnMeta;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/** Forward-only row stream over one table; keeps the JDBC connection it was given open. */
public final class RowIterator implements AutoCloseable {

    private final Connection connection;
    private final Statement statement;
    private final ResultSet resultSet;
    private final List<ColumnMeta> columns;
    /** False when the connection is shared with the next table and must survive this iterator. */
    private final boolean ownsConnection;
    private long rowsRead;

    RowIterator(Connection connection, Statement statement, ResultSet resultSet, List<ColumnMeta> columns,
                boolean ownsConnection) {
        this.connection = connection;
        this.statement = statement;
        this.resultSet = resultSet;
        this.columns = columns;
        this.ownsConnection = ownsConnection;
    }

    public List<ColumnMeta> columns() {
        return columns;
    }

    public long rowsRead() {
        return rowsRead;
    }

    public boolean next() throws SQLException {
        boolean hasNext = resultSet.next();
        if (hasNext) {
            rowsRead++;
        }
        return hasNext;
    }

    public Object read(int index) throws SQLException {
        return readValue(resultSet, index + 1, columns.get(index));
    }

    public Object[] row() throws SQLException {
        Object[] values = new Object[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            values[i] = read(i);
        }
        return values;
    }

    private static Object readValue(ResultSet rs, int index, ColumnMeta column) throws SQLException {
        String type = column.type();
        Object value;
        switch (type) {
            case "bit":
                return rs.getBytes(index);
            case "binary":
            case "varbinary":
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
                value = rs.getBytes(index);
                break;
            case "tinyint":
            case "smallint":
            case "mediumint":
            case "int":
            case "integer":
            case "bigint":
                value = rs.getObject(index);
                if (value instanceof Boolean bool) {
                    value = bool ? 1 : 0;
                }
                break;
            case "year":
                // MySQL YEAR is a number; Connector/J may hand back java.sql.Date, which would be
                // rendered as '2024-01-01' and rejected by numeric targets such as DM NUMBER(4).
                value = rs.getInt(index);
                break;
            case "decimal":
            case "numeric":
                value = rs.getBigDecimal(index);
                break;
            case "float":
                value = rs.getFloat(index);
                break;
            case "double":
            case "real":
                value = rs.getDouble(index);
                break;
            case "date":
                try {
                    value = rs.getObject(index, LocalDate.class);
                } catch (SQLException | AbstractMethodError e) {
                    value = rs.getDate(index);
                }
                break;
            case "datetime":
            case "timestamp":
                try {
                    value = rs.getObject(index, LocalDateTime.class);
                } catch (SQLException | AbstractMethodError e) {
                    value = rs.getTimestamp(index);
                }
                break;
            case "time":
                try {
                    value = rs.getObject(index, LocalTime.class);
                } catch (SQLException | AbstractMethodError e) {
                    value = rs.getString(index);
                }
                break;
            case "json":
                value = rs.getString(index);
                break;
            default:
                value = rs.getObject(index);
                if (value instanceof byte[] bytes) {
                    value = bytes;
                } else if (value instanceof BigDecimal) {
                    // keep as is
                } else if (value != null && !(value instanceof String) && !(value instanceof Number)
                        && !(value instanceof Boolean)) {
                    value = rs.getString(index);
                }
                break;
        }
        return rs.wasNull() ? null : value;
    }

    @Override
    public void close() {
        try {
            resultSet.close();
        } catch (SQLException ignored) {
            // ignore
        }
        try {
            statement.close();
        } catch (SQLException ignored) {
            // ignore
        }
        if (ownsConnection) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // ignore
            }
        }
    }
}
