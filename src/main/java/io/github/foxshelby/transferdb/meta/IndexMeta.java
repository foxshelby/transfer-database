package io.github.foxshelby.transferdb.meta;

import java.util.ArrayList;
import java.util.List;

public final class IndexMeta {
    public String name;
    public boolean unique;
    public String type = "BTREE";
    public List<IndexColumn> columns = new ArrayList<>();

    public IndexMeta() {
    }

    public IndexMeta(String name, boolean unique) {
        this.name = name;
        this.unique = unique;
    }

    public boolean isFullText() {
        return type != null && type.toUpperCase().contains("FULLTEXT");
    }

    public boolean isSpatial() {
        return type != null && type.toUpperCase().contains("SPATIAL");
    }

    public record IndexColumn(String name, Integer prefixLength) {
        public IndexColumn(String name) {
            this(name, null);
        }
    }
}
