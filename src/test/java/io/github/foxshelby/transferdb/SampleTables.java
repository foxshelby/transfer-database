package io.github.foxshelby.transferdb;

import io.github.foxshelby.transferdb.meta.ColumnMeta;
import io.github.foxshelby.transferdb.meta.ForeignKeyMeta;
import io.github.foxshelby.transferdb.meta.IndexMeta;
import io.github.foxshelby.transferdb.meta.TableMeta;

/** Shared metadata fixtures. */
public final class SampleTables {

    private SampleTables() {
    }

    public static ColumnMeta column(String name, String dataType, String columnType, long charLength,
                                    int precision, int scale) {
        ColumnMeta column = new ColumnMeta();
        column.name = name;
        column.dataType = dataType;
        column.columnType = columnType;
        column.charLength = charLength;
        column.precision = precision;
        column.scale = scale;
        column.nullable = true;
        return column;
    }

    public static TableMeta orders() {
        TableMeta table = new TableMeta();
        table.name = "orders";
        table.comment = "订单表";

        ColumnMeta id = column("id", "bigint", "bigint", 20, 20, 0);
        id.autoIncrement = true;
        id.nullable = false;
        table.columns.add(id);

        ColumnMeta orderNo = column("order_no", "varchar", "varchar(64)", 64, 0, 0);
        orderNo.nullable = false;
        orderNo.comment = "订单号";
        table.columns.add(orderNo);

        ColumnMeta amount = column("amount", "decimal", "decimal(10,2)", 10, 10, 2);
        amount.nullable = false;
        amount.defaultValue = "0.00";
        table.columns.add(amount);

        ColumnMeta status = column("status", "tinyint", "tinyint(1)", 1, 3, 0);
        status.defaultValue = "1";
        status.comment = "状态";
        table.columns.add(status);

        ColumnMeta createdAt = column("created_at", "datetime", "datetime", 19, 0, 0);
        createdAt.nullable = false;
        createdAt.defaultValue = "CURRENT_TIMESTAMP";
        table.columns.add(createdAt);

        ColumnMeta note = column("note", "text", "text", 65535, 0, 0);
        note.nullable = true;
        table.columns.add(note);

        table.primaryKey.add("id");
        table.hasAutoIncrement = true;

        IndexMeta unique = new IndexMeta("uk_order_no", true);
        unique.columns.add(new IndexMeta.IndexColumn("order_no"));
        table.indexes.add(unique);

        IndexMeta index = new IndexMeta("idx_created_at", false);
        index.columns.add(new IndexMeta.IndexColumn("created_at"));
        table.indexes.add(index);

        return table;
    }

    public static TableMeta orderItems() {
        TableMeta table = new TableMeta();
        table.name = "order_items";
        ColumnMeta id = column("id", "bigint", "bigint", 20, 20, 0);
        id.autoIncrement = true;
        id.nullable = false;
        table.columns.add(id);
        ColumnMeta orderId = column("order_id", "bigint", "bigint", 20, 20, 0);
        orderId.nullable = false;
        table.columns.add(orderId);
        ColumnMeta sku = column("sku", "varchar", "varchar(32)", 32, 0, 0);
        sku.nullable = false;
        table.columns.add(sku);
        table.primaryKey.add("id");
        table.hasAutoIncrement = true;

        ForeignKeyMeta fk = new ForeignKeyMeta();
        fk.name = "fk_order_items_order";
        fk.columns.add("order_id");
        fk.referencedTable = "orders";
        fk.referencedColumns.add("id");
        fk.onDelete = "CASCADE";
        table.foreignKeys.add(fk);
        return table;
    }
}
