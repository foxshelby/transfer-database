package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.dialect.DmDialect;
import io.github.foxshelby.transferdb.dialect.Dialect;
import io.github.foxshelby.transferdb.dialect.OracleDialect;
import io.github.foxshelby.transferdb.dialect.SqlServerDialect;
import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MergeUpsertTest {

    private static TableMeta table() {
        TableMeta table = new TableMeta();
        table.name = "users";
        table.primaryKey.add("id");
        table.columns.add(column("id", "bigint", "bigint"));
        table.columns.add(column("name", "varchar", "varchar(64)"));
        table.columns.add(column("score", "decimal", "decimal(5,2)"));
        return table;
    }

    private static ColumnMeta column(String name, String type, String columnType) {
        ColumnMeta column = new ColumnMeta();
        column.name = name;
        column.dataType = type;
        column.columnType = columnType;
        column.charLength = 64;
        return column;
    }

    private static final List<Object> VALUES = List.of(1L, "张三", new BigDecimal("98.50"));

    @Test
    void oracleUsesMergeWithDual() {
        Dialect dialect = new OracleDialect();
        String sql = dialect.mergeUpsert("\"demo\".\"users\"", table(), table().columns, VALUES);
        assertTrue(sql.startsWith("MERGE INTO \"demo\".\"users\" t USING (SELECT 1 AS \"id\""), sql);
        assertTrue(sql.contains("'张三' AS \"name\""), sql);
        assertTrue(sql.contains("FROM dual) s ON (t.\"id\" = s.\"id\")"), sql);
        assertTrue(sql.contains("WHEN MATCHED THEN UPDATE SET t.\"name\" = s.\"name\""), sql);
        assertTrue(sql.endsWith("WHEN NOT MATCHED THEN INSERT (\"id\", \"name\", \"score\") "
                + "VALUES (s.\"id\", s.\"name\", s.\"score\")"), sql);
    }

    @Test
    void sqlServerUsesBracketMerge() {
        Dialect dialect = new SqlServerDialect();
        String sql = dialect.mergeUpsert("[demo].[users]", table(), table().columns, VALUES);
        assertTrue(sql.contains("[demo].[users] AS t USING (SELECT 1 AS [id]"), sql);
        assertTrue(sql.contains(") AS s ON (t.[id] = s.[id])"), sql);
        assertTrue(sql.contains("WHEN MATCHED THEN UPDATE SET t.[name] = s.[name]"), sql);
        assertTrue(sql.contains("WHEN NOT MATCHED THEN INSERT ([id], [name], [score])"), sql);
        assertFalse(sql.contains("ON DUPLICATE"), sql);
    }

    @Test
    void dmUsesMergeWithDual() {
        Dialect dialect = new DmDialect();
        String sql = dialect.mergeUpsert("\"demo\".\"users\"", table(), table().columns, VALUES);
        assertTrue(sql.startsWith("MERGE INTO \"demo\".\"users\" t USING ("), sql);
        assertTrue(sql.contains("FROM dual) s ON (t.\"id\" = s.\"id\")"), sql);
        assertTrue(sql.contains("WHEN NOT MATCHED THEN INSERT"), sql);
    }

    @Test
    void mergeIsSkippedWithoutPrimaryKeyOrPkColumn() {
        Dialect dialect = new OracleDialect();
        TableMeta table = table();
        table.primaryKey.clear();
        assertNull(dialect.mergeUpsert("\"demo\".\"users\"", table, table.columns, VALUES));

        TableMeta partial = table();
        partial.columns.removeIf(column -> column.name.equals("id"));
        assertNull(dialect.mergeUpsert("\"demo\".\"users\"", partial, partial.columns, VALUES));
    }

    @Test
    void allThreeDialectsAdvertiseUpsert() {
        assertTrue(new OracleDialect().supportsUpsert());
        assertTrue(new SqlServerDialect().supportsUpsert());
        assertTrue(new DmDialect().supportsUpsert());
        assertEquals(true, new OracleDialect().usesMergeUpsert());
        assertEquals(true, new SqlServerDialect().usesMergeUpsert());
        assertEquals(true, new DmDialect().usesMergeUpsert());
    }
}
