package io.github.foxshelby.transferdb.meta;

import java.util.Locale;

/**
 * A column as reported by MySQL's information_schema.
 */
public final class ColumnMeta {
    public String name;
    public String dataType = "";
    public String columnType = "";
    public long charLength;
    public int precision;
    public int scale;
    public int datetimePrecision;
    public boolean nullable = true;
    public String defaultValue;
    public boolean autoIncrement;
    public String generationExpression = "";
    public String comment = "";
    public String columnKey = "";
    /** MySQL EXTRA column, e.g. {@code DEFAULT_GENERATED}. */
    public String extra = "";

    public boolean isUnsigned() {
        return columnType != null && columnType.toLowerCase(Locale.ROOT).contains("unsigned");
    }

    public boolean isGenerated() {
        return generationExpression != null && !generationExpression.isBlank();
    }

    public boolean isAutoIncrement() {
        return autoIncrement;
    }

    public String type() {
        return dataType == null ? "" : dataType.toLowerCase(Locale.ROOT);
    }

    public boolean isBooleanType() {
        String t = type();
        return t.equals("tinyint") && (columnType == null || columnType.startsWith("tinyint(1)"))
                || t.equals("bool") || t.equals("boolean");
    }

    public boolean isNumeric() {
        return switch (type()) {
            case "tinyint", "smallint", "mediumint", "int", "integer", "bigint",
                 "decimal", "numeric", "float", "double", "real", "year" -> true;
            default -> false;
        };
    }

    public boolean isInteger() {
        return switch (type()) {
            case "tinyint", "smallint", "mediumint", "int", "integer", "bigint" -> true;
            default -> false;
        };
    }

    public boolean isText() {
        return switch (type()) {
            case "char", "varchar", "tinytext", "text", "mediumtext", "longtext",
                 "enum", "set" -> true;
            default -> false;
        };
    }

    public boolean isBinary() {
        return switch (type()) {
            case "binary", "varbinary", "tinyblob", "blob", "mediumblob", "longblob",
                 "geometry", "point", "linestring", "polygon", "multipoint",
                 "multilinestring", "multipolygon", "geometrycollection" -> true;
            default -> false;
        };
    }

    /** MySQL 的空间类型（geometry / point / linestring / ...）。 */
    public boolean isGeometry() {
        return switch (type()) {
            case "geometry", "point", "linestring", "polygon", "multipoint",
                 "multilinestring", "multipolygon", "geometrycollection" -> true;
            default -> false;
        };
    }

    /**
     * 以 WKT 文本读取几何列时使用的副本：让读取和字面量生成按字符串处理，
     * 同时不改动 DDL 使用的原始元数据（列类型仍由方言按 geometryAsText 决定）。
     */
    public ColumnMeta asTextColumn() {
        ColumnMeta copy = new ColumnMeta();
        copy.name = name;
        copy.dataType = "longtext";
        copy.columnType = "longtext";
        copy.nullable = nullable;
        copy.defaultValue = defaultValue;
        copy.extra = extra;
        copy.comment = comment;
        copy.generationExpression = generationExpression;
        copy.columnKey = columnKey;
        return copy;
    }

    public boolean isTemporal() {
        return switch (type()) {
            case "date", "datetime", "timestamp", "time" -> true;
            default -> false;
        };
    }

    public boolean isJson() {
        return type().equals("json");
    }

    /** Best effort display name, e.g. {@code varchar(64)}. */
    public String displayType() {
        return columnType == null || columnType.isBlank() ? dataType : columnType;
    }
}
