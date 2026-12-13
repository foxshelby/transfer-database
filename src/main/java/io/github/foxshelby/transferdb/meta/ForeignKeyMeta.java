package io.github.foxshelby.transferdb.meta;

import java.util.ArrayList;
import java.util.List;

public final class ForeignKeyMeta {
    public String name;
    public List<String> columns = new ArrayList<>();
    public String referencedTable;
    public List<String> referencedColumns = new ArrayList<>();
    public String onDelete = "NO ACTION";
    public String onUpdate = "NO ACTION";
}
