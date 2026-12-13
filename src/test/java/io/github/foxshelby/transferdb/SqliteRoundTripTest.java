package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.config.DdlOptions;
import io.github.foxshelby.transferdb.dialect.Dialect;
import io.github.foxshelby.transferdb.dialect.Dialects;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.IndexMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Generates SQLite SQL and actually executes it with sqlite-jdbc. */
class SqliteRoundTripTest {

    @Test
    void generatedSqlRunsOnSqlite() throws Exception {
        Dialect dialect = Dialects.get("sqlite");
        TableMeta table = SampleTables.orders();
        DdlOptions options = new DdlOptions();
        String ddl = dialect.createTable(table, "demo", options);

        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
             Statement statement = connection.createStatement()) {
            statement.execute(ddl);
            for (IndexMeta index : table.indexes) {
                statement.execute(dialect.createIndex("demo", table, index, index.name));
            }

            List<String> columns = new ArrayList<>();
            for (ColumnMeta column : table.columns) {
                columns.add(column.name);
            }
            String qualified = dialect.qualify("demo", "orders");
            String prefix = dialect.insertPrefix(qualified, columns, table, false);
            Object[] row = {1L, "A-001", new BigDecimal("12.30"), 1, LocalDateTime.of(2024, 5, 6, 7, 8, 9), "hello"};
            StringBuilder values = new StringBuilder("(");
            for (int i = 0; i < row.length; i++) {
                if (i > 0) {
                    values.append(", ");
                }
                values.append(dialect.literal(row[i], table.columns.get(i)));
            }
            values.append(')');
            statement.execute(prefix + values + dialect.insertSuffix(table, columns, false));

            try (ResultSet rs = statement.executeQuery(
                    "SELECT id, order_no, amount, status, created_at, note FROM orders")) {
                assertTrue(rs.next());
                assertEquals(1L, rs.getLong("id"));
                assertEquals("A-001", rs.getString("order_no"));
                assertEquals(0, new BigDecimal("12.30").compareTo(rs.getBigDecimal("amount")));
                assertEquals(1, rs.getInt("status"));
                assertEquals("2024-05-06 07:08:09", rs.getString("created_at"));
                assertEquals("hello", rs.getString("note"));
            }

            try (ResultSet indexes = statement.executeQuery("PRAGMA index_list('orders')")) {
                int count = 0;
                while (indexes.next()) {
                    count++;
                }
                assertEquals(2, count);
            }
        }
    }

    @Test
    void upsertSuffixUsesPrimaryKey() {
        Dialect dialect = Dialects.get("sqlite");
        TableMeta table = SampleTables.orders();
        String suffix = dialect.insertSuffix(table, List.of("id", "order_no"), true);
        assertTrue(suffix.contains("ON CONFLICT"), suffix);
    }

    @Test
    void sqliteHasNoSchemaPrefix() {
        Dialect dialect = Dialects.get("sqlite");
        assertEquals("\"orders\"", dialect.qualify("demo", "orders"));
    }
}
