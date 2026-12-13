package io.github.foxshelby.transferdb.meta;

import java.util.ArrayList;
import java.util.List;

/**
 * Everything the SQL generators need to know about one MySQL table.
 */
public final class TableMeta {
    public String name;
    public String engine = "InnoDB";
    public String comment = "";
    public long estimatedRows;
    public List<ColumnMeta> columns = new ArrayList<>();
    public List<String> primaryKey = new ArrayList<>();
    public List<IndexMeta> indexes = new ArrayList<>();
    public List<ForeignKeyMeta> foreignKeys = new ArrayList<>();
    /** True when at least one column is part of the primary key and auto increment. */
    public boolean hasAutoIncrement;

    public ColumnMeta column(String columnName) {
        for (ColumnMeta c : columns) {
            if (c.name.equalsIgnoreCase(columnName)) {
                return c;
            }
        }
        return null;
    }

    public boolean hasPrimaryKey() {
        return !primaryKey.isEmpty();
    }
}
